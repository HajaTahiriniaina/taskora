<?php

namespace App\Tests\Controller;

use App\Entity\Invitation;
use App\Tests\Support\ApiTestCase;
use Monolog\Handler\TestHandler;
use Monolog\Logger;
use PHPUnit\Framework\Attributes\TestDox;
use Psr\Log\LoggerInterface;

/**
 * U12 (B-ADR-5 §6) — un secret par appelant : /internal/notifications n'accepte que
 * INTERNAL_SECRET_BOARD_TO_SYMFONY (board-service) ; /internal/invitations/claim n'accepte que
 * INTERNAL_API_SECRET (identity-service). Les deux variables égales, ou celle qui protège un
 * endpoint vide → 401 partout où elle protège.
 *
 * U14 (phase-3-board-workorder-t0-t1.md §14.3, U14-T1, cas S1–S10) — le claim accepte aussi
 * INTERNAL_SECRET_IDENTITY_TO_BOARD (adresse fixe : identity envoie ce secret quelle que soit la
 * destination) ; /internal/notifications n'accepte toujours que INTERNAL_SECRET_BOARD_TO_SYMFONY.
 * Valeurs factices générées à l'exécution, jamais affichées.
 */
final class InternalSecretPerCallerTest extends ApiTestCase
{
    private const DENIED = ['error' => 'Accès interne refusé.'];

    private function notifications(?string $secret): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];
        [$status, $json] = $this->api('POST', '/internal/notifications', null,
            '{"eventId":"3f2c1a7e-9b4d-4e6f-8a1c-2d5e7f9a0b1c","type":"board_invite","actorId":null,"recipientIds":[999999],"message":"x"}', $headers);

        return [$status, $json];
    }

    private function claim(?string $secret): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];
        [$status, $json] = $this->api('POST', '/internal/invitations/claim', null,
            '{"eventId":"0b7c1e9a-3f5d-4c2b-9a51-6f0e2d8c4a17","userId":999999,"email":"personne@exemple.test"}', $headers);

        return [$status, $json];
    }

    #[TestDox('U12 — /internal/notifications : refuse INTERNAL_API_SECRET et un secret aléatoire, accepte INTERNAL_SECRET_BOARD_TO_SYMFONY')]
    public function testNotificationsAcceptOnlyBoardSecret(): void
    {
        self::assertSame([401, self::DENIED], $this->notifications(self::IDENTITY_SECRET));
        self::assertSame([401, self::DENIED], $this->notifications('aleatoire-'.bin2hex(random_bytes(16))));
        self::assertSame([200, ['created' => 0]], $this->notifications(self::BOARD_SECRET));
    }

    #[TestDox('U12 — /internal/invitations/claim : refuse INTERNAL_SECRET_BOARD_TO_SYMFONY, accepte INTERNAL_API_SECRET')]
    public function testClaimAcceptsOnlyIdentitySecret(): void
    {
        self::assertSame([401, self::DENIED], $this->claim(self::BOARD_SECRET));
        [$status, $json] = $this->claim(self::IDENTITY_SECRET);
        self::assertSame([404, ['error' => 'Utilisateur introuvable.']], [$status, $json], 'secret accepté : contrôle suivant (utilisateur)');
    }

    #[TestDox('U12 — les deux variables égales → 401 sur les deux endpoints')]
    public function testEqualSecretsRefusedEverywhere(): void
    {
        $this->setSecrets(self::BOARD_SECRET, self::BOARD_SECRET);
        $this->boot();
        self::assertSame([401, self::DENIED], $this->notifications(self::BOARD_SECRET));
        self::assertSame([401, self::DENIED], $this->claim(self::BOARD_SECRET));
        self::assertSame(0, $this->countSql('SELECT COUNT(*) FROM notification'));
    }

    #[TestDox('U12 — INTERNAL_SECRET_BOARD_TO_SYMFONY vide → 401 sur /internal/notifications ; le claim reste servi')]
    public function testEmptyBoardSecret(): void
    {
        $this->setSecrets(self::IDENTITY_SECRET, '');
        $this->boot();
        self::assertSame([401, self::DENIED], $this->notifications(''));
        [$status] = $this->claim(self::IDENTITY_SECRET);
        self::assertSame(404, $status);
    }

    #[TestDox('U12 — INTERNAL_API_SECRET vide → 401 sur le claim ; /internal/notifications reste servi')]
    public function testEmptyIdentitySecret(): void
    {
        $this->setSecrets('', self::BOARD_SECRET);
        $this->boot();
        self::assertSame([401, self::DENIED], $this->claim(''));
        self::assertSame([200, ['created' => 0]], $this->notifications(self::BOARD_SECRET));
        self::assertSame(0, $this->countSql('SELECT COUNT(*) FROM invitation'));
    }

    // ------------------------------------------------------------------ U14 (§14.3, U14-T1)

    private const UNKNOWN_USER = [404, ['error' => 'Utilisateur introuvable.']];

    private ?TestHandler $logs = null;

    private static function fresh(string $prefix): string
    {
        return $prefix.'-'.bin2hex(random_bytes(16));
    }

    /**
     * Pose les trois secrets, redémarre le noyau et branche un TestHandler sur le journal de
     * l'application (celui qu'utilise InternalCaller).
     */
    private function configure(?string $identity, ?string $board, ?string $identityToBoard): void
    {
        $this->setSecrets($identity, $board, $identityToBoard);
        $this->boot();
        $this->logs = new TestHandler();
        $logger = static::getContainer()->get(LoggerInterface::class);
        self::assertInstanceOf(Logger::class, $logger);
        $logger->pushHandler($this->logs);
    }

    /** @return list<string> messages de niveau ERROR ou plus depuis le dernier configure() */
    private function errors(): array
    {
        $out = [];
        foreach ($this->logs?->getRecords() ?? [] as $record) {
            if ($record['level'] >= 400) {
                $out[] = (string) $record['message'];
            }
        }

        return $out;
    }

    /** Tout ce qui a été journalisé depuis le dernier configure() (message, contexte, extra). */
    private function journal(): string
    {
        $out = '';
        foreach ($this->logs?->getRecords() ?? [] as $record) {
            $out .= $record['message']."\n".json_encode([$record['context'], $record['extra']])."\n";
        }

        return $out;
    }

    /**
     * Invitée inscrite avec une invitation en attente : un claim accepté écrirait en base.
     *
     * @return array{0: int, 1: string}
     */
    private function claimable(): array
    {
        $alice = $this->user('alice@exemple.test', 'Alice Martin');
        $dora = $this->user('dora@exemple.test', 'Dora');
        $board = $this->board($alice, 'Lancement produit');
        $this->em->persist(new Invitation($board, 'dora@exemple.test', $alice));
        $this->em->flush();

        return [(int) $dora->getId(), 'dora@exemple.test'];
    }

    private function claimFor(?string $secret, int $userId, string $email): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];
        [$status, $json] = $this->api('POST', '/internal/invitations/claim', null,
            (string) json_encode(['eventId' => '0b7c1e9a-3f5d-4c2b-9a51-6f0e2d8c4a17', 'userId' => $userId, 'email' => $email]), $headers);

        return [$status, $json];
    }

    #[TestDox('U14 — S1 : le claim accepte INTERNAL_SECRET_IDENTITY_TO_BOARD (jamais 401)')]
    public function testU14S1ClaimAcceptsIdentityToBoardSecret(): void
    {
        $toBoard = self::fresh('itb');
        $this->configure(self::fresh('api'), self::fresh('b2s'), $toBoard);
        self::assertSame(self::UNKNOWN_USER, $this->claim($toBoard), 'secret accepté : contrôle suivant (utilisateur)');

        [$userId, $email] = $this->claimable();
        [$status, $json] = $this->claimFor($toBoard, $userId, $email);
        self::assertSame(200, $status);
        self::assertSame(1, $json['claimed'] ?? null);
    }

    #[TestDox('U14 — S2 : le claim accepte toujours INTERNAL_API_SECRET')]
    public function testU14S2ClaimStillAcceptsApiSecret(): void
    {
        $api = self::fresh('api');
        $this->configure($api, self::fresh('b2s'), self::fresh('itb'));
        self::assertSame(self::UNKNOWN_USER, $this->claim($api));
    }

    #[TestDox('U14 — S3 : le claim refuse INTERNAL_SECRET_BOARD_TO_SYMFONY, un secret aléatoire et l\'absence d\'en-tête (401, aucune écriture)')]
    public function testU14S3ClaimRefusesOtherSecrets(): void
    {
        $board = self::fresh('b2s');
        $this->configure(self::fresh('api'), $board, self::fresh('itb'));
        [$userId, $email] = $this->claimable();
        $before = $this->fingerprint();
        foreach (['INTERNAL_SECRET_BOARD_TO_SYMFONY' => $board, 'aléatoire' => self::fresh('aleatoire'), 'absent' => null] as $label => $secret) {
            self::assertSame([401, self::DENIED], $this->claimFor($secret, $userId, $email), $label);
        }
        self::assertSame($before, $this->fingerprint());
    }

    #[TestDox('U14 — S4 : /internal/notifications refuse les deux secrets d\'identity et accepte INTERNAL_SECRET_BOARD_TO_SYMFONY')]
    public function testU14S4NotificationsRefuseIdentitySecrets(): void
    {
        $api = self::fresh('api');
        $board = self::fresh('b2s');
        $toBoard = self::fresh('itb');
        $this->configure($api, $board, $toBoard);
        self::assertSame([401, self::DENIED], $this->notifications($toBoard), 'INTERNAL_SECRET_IDENTITY_TO_BOARD');
        self::assertSame([401, self::DENIED], $this->notifications($api), 'INTERNAL_API_SECRET');
        self::assertSame([200, ['created' => 0]], $this->notifications($board));
    }

    #[TestDox('U14 — S5 : INTERNAL_SECRET_IDENTITY_TO_BOARD vide → claim comme aujourd\'hui (seul INTERNAL_API_SECRET accepté)')]
    public function testU14S5EmptyIdentityToBoardSecret(): void
    {
        $api = self::fresh('api');
        $this->configure($api, self::fresh('b2s'), '');
        self::assertSame(self::UNKNOWN_USER, $this->claim($api));
        self::assertSame([401, self::DENIED], $this->claim(''), 'en-tête vide');
        self::assertSame([401, self::DENIED], $this->claim(self::fresh('aleatoire')));
        self::assertSame([], $this->errors(), 'configuration valide : aucune erreur');
    }

    #[TestDox('U14 — S6 : INTERNAL_API_SECRET vide → le claim accepte INTERNAL_SECRET_IDENTITY_TO_BOARD et refuse un en-tête vide')]
    public function testU14S6EmptyApiSecret(): void
    {
        $toBoard = self::fresh('itb');
        $this->configure('', self::fresh('b2s'), $toBoard);
        self::assertSame(self::UNKNOWN_USER, $this->claim($toBoard));
        self::assertSame([401, self::DENIED], $this->claim(''), 'en-tête vide');
        self::assertSame([401, self::DENIED], $this->claim(null), 'en-tête absent');
    }

    #[TestDox('U14 — S7 : les deux secrets d\'identity vides → 401 sur le claim, ERROR qui nomme les deux variables ; /internal/notifications servi')]
    public function testU14S7BothIdentitySecretsEmpty(): void
    {
        $board = self::fresh('b2s');
        $this->configure('', $board, '');
        self::assertSame([401, self::DENIED], $this->claim(''));
        self::assertSame([401, self::DENIED], $this->claim(self::fresh('aleatoire')));
        self::assertNotEmpty($this->errors(), 'journal ERROR capturé');
        $named = array_filter($this->errors(), fn (string $m): bool => str_contains($m, 'INTERNAL_SECRET_IDENTITY_TO_BOARD') && str_contains($m, 'INTERNAL_API_SECRET'));
        self::assertNotEmpty($named, 'un journal ERROR nomme INTERNAL_SECRET_IDENTITY_TO_BOARD et INTERNAL_API_SECRET');
        self::assertSame([200, ['created' => 0]], $this->notifications($board));
        self::assertSame(0, $this->countSql('SELECT COUNT(*) FROM invitation'));
    }

    #[TestDox('U14 — S8 : INTERNAL_SECRET_IDENTITY_TO_BOARD = INTERNAL_API_SECRET → 401 sur le claim quelle que soit la valeur, ERROR sans valeur ; /internal/notifications servi')]
    public function testU14S8IdentitySecretsEqual(): void
    {
        $same = self::fresh('identite');
        $board = self::fresh('b2s');
        $this->configure($same, $board, $same);
        self::assertSame([401, self::DENIED], $this->claim($same), 'valeur commune');
        self::assertSame([401, self::DENIED], $this->claim(self::fresh('aleatoire')));
        self::assertSame([401, self::DENIED], $this->claim(null));
        self::assertNotEmpty($this->errors(), 'journal ERROR attendu');
        self::assertStringNotContainsString($same, $this->journal());
        self::assertSame([200, ['created' => 0]], $this->notifications($board));
    }

    #[TestDox('U14 — S9 : INTERNAL_SECRET_IDENTITY_TO_BOARD = INTERNAL_SECRET_BOARD_TO_SYMFONY → 401 sur les deux endpoints')]
    public function testU14S9IdentityToBoardEqualsBoardSecret(): void
    {
        $api = self::fresh('api');
        $same = self::fresh('commun');
        $this->configure($api, $same, $same);
        self::assertSame([401, self::DENIED], $this->notifications($same), '/internal/notifications');
        self::assertSame([401, self::DENIED], $this->claim($same), 'claim, valeur commune');
        self::assertSame([401, self::DENIED], $this->claim($api), 'claim, INTERNAL_API_SECRET');
        self::assertNotEmpty($this->errors(), 'journal ERROR attendu');
        self::assertStringNotContainsString($same, $this->journal());
        self::assertSame(0, $this->countSql('SELECT COUNT(*) FROM notification'));
    }

    #[TestDox('U14 — S10 : aucune des trois valeurs de secret dans les journaux capturés')]
    public function testU14S10NoSecretInLogs(): void
    {
        $api = self::fresh('api');
        $board = self::fresh('b2s');
        $toBoard = self::fresh('itb');
        $configurations = [
            'distincts' => [$api, $board, $toBoard],
            'INTERNAL_SECRET_IDENTITY_TO_BOARD vide' => [$api, $board, ''],
            'INTERNAL_API_SECRET vide' => ['', $board, $toBoard],
            'secrets d\'identity vides' => ['', $board, ''],
            'identity = api' => [$api, $board, $api],
            'identity = board' => [$api, $board, $board],
            'api = board' => [$board, $board, $toBoard],
        ];
        $file = static::getContainer()->getParameter('kernel.logs_dir').'/test.log';
        clearstatcache();
        $offset = is_file($file) ? (int) filesize($file) : 0;
        $journal = '';
        foreach ($configurations as $label => [$identity, $boardSecret, $identityToBoard]) {
            $this->configure($identity, $boardSecret, $identityToBoard);
            foreach ([$api, $board, $toBoard, self::fresh('aleatoire'), '', null] as $sent) {
                $this->claim($sent);
                $this->notifications($sent);
            }
            $journal .= $label."\n".$this->journal();
        }
        self::ensureKernelShutdown();
        clearstatcache();
        // Fichier du gestionnaire fingers_crossed de when@test : seulement ce qu'ont écrit ces requêtes.
        $journal .= is_file($file) ? (string) file_get_contents($file, false, null, $offset) : '';
        foreach (['INTERNAL_API_SECRET' => $api, 'INTERNAL_SECRET_BOARD_TO_SYMFONY' => $board, 'INTERNAL_SECRET_IDENTITY_TO_BOARD' => $toBoard] as $name => $value) {
            self::assertStringNotContainsString($value, $journal, sprintf('valeur de %s journalisée', $name));
        }
    }
}
