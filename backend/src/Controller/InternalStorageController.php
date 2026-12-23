<?php

namespace App\Controller;

use App\Service\InternalCaller;
use App\Service\Uploads;
use App\Storage\FileStorage;
use Doctrine\DBAL\Connection;
use Psr\Log\LoggerInterface;
use Symfony\Component\HttpFoundation\JsonResponse;
use Symfony\Component\HttpFoundation\Request;
use Symfony\Component\HttpKernel\Attribute\AsController;
use Symfony\Component\HttpKernel\Exception\BadRequestHttpException;
use Symfony\Component\Routing\Attribute\Route;

/**
 * Inspection des objets du stockage, appelée par board-service avant la transaction d'un commentaire
 * (T4, B-ADR-6, B-ADR-16, U10), contrat docs/contracts/openapi/symfony.internal.yaml
 * (inspectStorageObjects) : secret INTERNAL_SECRET_BOARD_TO_SYMFONY, ou INTERNAL_SECRET_BOARD_TO_ATTACHMENT
 * pendant la transition T4 (InternalCaller::requireStorageCaller), contrôlé avant le corps ; lecture seule par FileStorage::info, sans effet ; une entrée par clé demandée,
 * `objects` toujours un objet JSON ; toute erreur du stockage autre qu'« objet absent » → 500.
 * Journaux : jamais de clé ni de nom de fichier ; une erreur du stockage est journalisée en ERROR avec
 * le nombre de clés seulement.
 */
#[AsController]
class InternalStorageController
{
    private const MAX_KEYS = 50;
    private const MAX_KEY_LENGTH = 255;
    private const MAX_RELEASE_KEYS = 5000;
    private const BATCH = 1000;
    private const UUID = '/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/Di';
    private const REQUIRED = 'Le champ "keys" est obligatoire.';
    private const INVALID = 'Le champ "keys" est invalide.';
    private const INTERNAL_ERROR = 'Erreur interne du serveur.';

    public function __construct(
        private FileStorage $storage,
        private InternalCaller $caller,
        private LoggerInterface $logger,
        private Connection $connection,
    ) {}

    #[Route('/internal/storage/inspect', methods: ['POST'])]
    public function inspect(Request $request): JsonResponse
    {
        $this->caller->requireStorageCaller($request);
        $keys = $this->keys($request);

        $objects = [];
        try {
            foreach ($keys as $key) {
                $objects[$key] = Uploads::keyFromUrl('/uploads/'.$key) === $key ? $this->info($key) : null;
            }
        } catch (\Throwable) {
            // Ni clé, ni message d'exception (il peut citer une clé) : le nombre de clés seulement.
            $this->logger->error('Inspection du stockage impossible ({count} clés demandées).', ['count' => count($keys)]);

            return new JsonResponse(['error' => self::INTERNAL_ERROR], 500);
        }

        $response = new JsonResponse();
        $response->setEncodingOptions(JsonResponse::DEFAULT_ENCODING_OPTIONS | JSON_FORCE_OBJECT);
        $response->setData(['objects' => $objects]);

        return $response;
    }

    /**
     * Libération des objets du stockage après une purge (T5, B-ADR-17 point 7), contrat
     * symfony.internal.yaml#releaseStorageKeys : secret de board (ancien ou nouveau), contrôlé avant le corps ; clés
     * dédoublonnées ; clés dangereuses comme chemin de fichier ignorées et comptées ; suppression par
     * lots de 1 000 ; reçu internal_event_receipt écrit APRÈS toutes les suppressions (un échec ne
     * laisse aucun reçu : le rejeu supprime de nouveau, un objet absent est un succès). Aucune clé
     * dans un journal.
     */
    #[Route('/internal/storage/release', methods: ['POST'])]
    public function release(Request $request): JsonResponse
    {
        $this->caller->requireStorageCaller($request);
        [$eventId, $keys] = $this->releaseBody($request);

        if (false !== $this->connection->fetchOne('SELECT 1 FROM internal_event_receipt WHERE event_id = ?', [$eventId])) {
            $this->logger->info('Libération du stockage rejouée : aucune clé touchée.');

            return new JsonResponse(['released' => 0, 'skipped' => 0]);
        }

        $safe = [];
        $skipped = 0;
        foreach ($keys as $key) {
            if (self::isDangerous($key)) {
                ++$skipped;
            } else {
                $safe[] = $key;
            }
        }
        if ($skipped > 0) {
            $this->logger->warning('Libération du stockage : {count} clés ignorées (chemin invalide).', ['count' => $skipped]);
        }

        try {
            foreach (array_chunk($safe, self::BATCH) as $batch) {
                $this->storage->deleteMany($batch);
            }
        } catch (\Throwable) {
            // Ni clé, ni message d'exception (il peut citer une clé) : le nombre de clés seulement.
            $this->logger->error('Libération du stockage impossible ({count} clés demandées).', ['count' => count($safe)]);

            return new JsonResponse(['error' => self::INTERNAL_ERROR], 500);
        }

        try {
            $this->connection->executeStatement(
                "INSERT INTO internal_event_receipt (event_id, type, received_at) VALUES (?, 'StorageKeysReleased', NOW())",
                [$eventId]
            );
        } catch (\Throwable $e) {
            // Livraison concurrente du même eventId, reçu validé pendant nos suppressions : déjà traité.
            if (false === $this->connection->fetchOne('SELECT 1 FROM internal_event_receipt WHERE event_id = ?', [$eventId])) {
                $this->logger->error('Libération du stockage : reçu non écrit ({class}).', ['class' => $e::class]);

                return new JsonResponse(['error' => self::INTERNAL_ERROR], 500);
            }
            $this->logger->info('Reçu de libération déjà enregistré par une livraison concurrente.');
        }

        $this->logger->info('Libération du stockage : {released} clés libérées, {skipped} ignorées.', ['released' => count($safe), 'skipped' => $skipped]);

        return new JsonResponse(['released' => count($safe), 'skipped' => $skipped]);
    }

    /** Clé inutilisable comme chemin de fichier : contrôle, antislash, chemin absolu, segment . ou .. */
    private static function isDangerous(string $key): bool
    {
        if (1 === preg_match('/[\x00-\x1F\x7F\\\\]/', $key) || str_starts_with($key, '/')) {
            return true;
        }

        return [] !== array_intersect(explode('/', $key), ['.', '..']);
    }

    /**
     * Corps : objet JSON à deux champs, `eventId` (UUID) et `keys` (liste de 1 à 5 000 chaînes non
     * vides de 255 caractères au plus ; les doublons sont admis et dédoublonnés).
     *
     * @return array{0: string, 1: list<string>} eventId en minuscules, clés distinctes dans l'ordre de première occurrence
     */
    private function releaseBody(Request $request): array
    {
        $data = json_decode($request->getContent());
        if (!$data instanceof \stdClass) {
            throw new BadRequestHttpException('JSON invalide.');
        }
        $data = get_object_vars($data);
        foreach (array_keys($data) as $field) {
            if (!in_array($field, ['eventId', 'keys'], true)) {
                throw new BadRequestHttpException(sprintf('Le champ "%s" est inconnu.', $field));
            }
        }
        foreach (['eventId', 'keys'] as $field) {
            if (null === ($data[$field] ?? null)) {
                throw new BadRequestHttpException(sprintf('Le champ "%s" est obligatoire.', $field));
            }
        }
        if (!is_string($data['eventId']) || 1 !== preg_match(self::UUID, $data['eventId'])) {
            throw new BadRequestHttpException('Le champ "eventId" est invalide.');
        }
        $keys = $data['keys'];
        if (!is_array($keys) || [] === $keys || count($keys) > self::MAX_RELEASE_KEYS) {
            throw new BadRequestHttpException(self::INVALID);
        }
        $distinct = [];
        foreach ($keys as $key) {
            if (!is_string($key) || '' === $key || mb_strlen($key) > self::MAX_KEY_LENGTH) {
                throw new BadRequestHttpException(self::INVALID);
            }
            $distinct[$key] = true;
        }

        return [strtolower($data['eventId']), array_map('strval', array_keys($distinct))];
    }

    /** @return array{type: string, size: int}|null */
    private function info(string $key): ?array
    {
        $info = $this->storage->info($key);
        if (null === $info) {
            return null;
        }

        return ['type' => (string) $info['type'], 'size' => (int) $info['size']];
    }

    /**
     * Corps : objet JSON ; `keys` liste JSON de 1 à 50 chaînes non vides, distinctes (octets), de
     * 255 caractères au plus ; autres champs ignorés.
     *
     * @return list<string>
     */
    private function keys(Request $request): array
    {
        $content = $request->getContent();
        $data = '' === $content ? new \stdClass() : json_decode($content);
        if (!$data instanceof \stdClass) {
            throw new BadRequestHttpException('JSON invalide.');
        }
        $keys = $data->keys ?? null;
        if (null === $keys) {
            throw new BadRequestHttpException(self::REQUIRED);
        }
        // Une liste JSON est décodée en tableau PHP ; un objet JSON, même à clés numériques, en stdClass.
        if (!is_array($keys) || [] === $keys || count($keys) > self::MAX_KEYS) {
            throw new BadRequestHttpException(self::INVALID);
        }
        $seen = [];
        foreach ($keys as $key) {
            if (!is_string($key) || '' === $key || mb_strlen($key) > self::MAX_KEY_LENGTH || isset($seen[$key])) {
                throw new BadRequestHttpException(self::INVALID);
            }
            $seen[$key] = true;
        }

        return array_values($keys);
    }
}
