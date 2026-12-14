<?php

namespace App\Service;

use Doctrine\DBAL\Connection;
use Psr\Log\LoggerInterface;

/**
 * Une passe de la purge planifiée côté Symfony (T5, B-ADR-17 point 8) : autorisation locale
 * (TRASH_PURGE_ENABLED ≠ off), interrupteur = api, verrou nommé GET_LOCK('taskora.trash-purge', 0)
 * sur la connexion DBAL, relecture de l'interrupteur, Trash::purgeExpired, RELEASE_LOCK dans un
 * finally. Le verrou nommé est commun avec board-service : jamais deux purges à la fois.
 */
class TrashPurgePass
{
    public const LOCK = 'taskora.trash-purge';

    public function __construct(
        private TrashPurgeSwitch $switch,
        private Trash $trash,
        private Connection $connection,
        private LoggerInterface $logger,
        private ?string $enabled = null,
    ) {}

    /**
     * @return array{outcome: string, reason?: string, owner: string, boards?: int, lists?: int, cards?: int, durationMs?: int, error?: string}
     */
    public function run(): array
    {
        $owner = $this->switch->owner();
        if (!$this->isEnabled()) {
            return ['outcome' => 'skipped', 'reason' => 'disabled', 'owner' => $owner];
        }
        if ('api' !== $owner) {
            return ['outcome' => 'skipped', 'reason' => 'unreadable' === $owner ? 'switch-unreadable' : 'switch-off', 'owner' => $owner];
        }
        if (!$this->acquireLock()) {
            return ['outcome' => 'skipped', 'reason' => 'global-lock', 'owner' => $owner];
        }
        $started = hrtime(true);
        try {
            // Relecture après la prise du verrou : l'autre côté a pu devenir propriétaire entre-temps.
            $owner = $this->switch->owner();
            if ('api' !== $owner) {
                return ['outcome' => 'skipped', 'reason' => 'unreadable' === $owner ? 'switch-unreadable' : 'switch-off', 'owner' => $owner];
            }
            $removed = $this->trash->purgeExpired();

            return [
                'outcome' => 'executed',
                'owner' => $owner,
                'boards' => (int) $removed['boards'],
                'lists' => (int) $removed['lists'],
                'cards' => (int) $removed['cards'],
                'durationMs' => (int) ((hrtime(true) - $started) / 1_000_000),
            ];
        } catch (\Throwable $e) {
            // Jamais le message (il peut citer une clé ou un nom) : le nom court de la classe.
            $this->logger->error('Purge de la corbeille en échec ({class}).', ['class' => $e::class]);

            return ['outcome' => 'failed', 'owner' => $owner, 'error' => (new \ReflectionClass($e))->getShortName()];
        } finally {
            $this->releaseLock();
        }
    }

    /** @return array{enabled: bool, owner: string, active: bool} */
    public function status(): array
    {
        $owner = $this->switch->owner();
        $enabled = $this->isEnabled();

        return ['enabled' => $enabled, 'owner' => $owner, 'active' => $enabled && 'api' === $owner];
    }

    /** Prend le verrou nommé commun, sans attente. */
    public function acquireLock(): bool
    {
        return 1 === (int) $this->connection->fetchOne('SELECT GET_LOCK(?, 0)', [self::LOCK]);
    }

    /** Libère le verrou nommé ; une erreur de libération ne masque jamais le résultat de la passe. */
    public function releaseLock(): void
    {
        try {
            $this->connection->fetchOne('SELECT RELEASE_LOCK(?)', [self::LOCK]);
        } catch (\Throwable) {
            $this->connection->close(); // la fermeture de la session libère le verrou côté serveur
        }
    }

    /** Seule la valeur « off » désactive la purge (absente ou autre : active). */
    private function isEnabled(): bool
    {
        return 'off' !== strtolower(trim((string) $this->enabled));
    }
}
