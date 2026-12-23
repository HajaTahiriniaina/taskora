<?php

namespace App\Tests\Controller;

use App\Tests\Support\ApiTestCase;
use Monolog\Handler\TestHandler;
use Monolog\Logger;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;
use Psr\Log\LoggerInterface;

/**
 * SC-NOTIF-038 (critique) — /internal/notifications accepte INTERNAL_SECRET_BOARD_TO_SYMFONY ou
 * INTERNAL_SECRET_BOARD_TO_NOTIFICATION (transition T3, D-NOTIF-4 = a), et lui seul. Variable nouvelle
 * vide → ignorée. Valeurs égales → 401 et journal ERROR sans valeur. Valeurs factices générées à
 * l'exécution.
 */
final class InternalNotificationsSecondSecretTest extends ApiTestCase
{
    private const DENIED = [401, ['error' => 'Accès interne refusé.']];
    private const ACCEPTED = [200, ['created' => 0]];
    private const NEW = 'INTERNAL_SECRET_BOARD_TO_NOTIFICATION';

    private ?string $previousNew = null;
    private ?TestHandler $logs = null;
    private string $api;
    private string $old;
    private string $new;
    private string $identity;

    protected function setUp(): void
    {
        $this->previousNew = $_SERVER[self::NEW] ?? null;
        parent::setUp();
        $this->api = self::fresh('api');
        $this->old = self::fresh('b2s');
        $this->new = self::fresh('b2n');
        $this->identity = self::fresh('itb');
    }

    protected function tearDown(): void
    {
        self::putNew($this->previousNew);
        parent::tearDown();
    }

    private static function fresh(string $prefix): string
    {
        return $prefix.'-'.bin2hex(random_bytes(16));
    }

    private static function putNew(?string $value): void
    {
        if (null === $value) {
            unset($_SERVER[self::NEW], $_ENV[self::NEW]);
            putenv(self::NEW);
        } else {
            $_SERVER[self::NEW] = $_ENV[self::NEW] = $value;
            putenv(self::NEW.'='.$value);
        }
    }

    private function configure(?string $api, ?string $old, ?string $new, ?string $identity): void
    {
        $this->setSecrets($api, $old, $identity);
        self::putNew($new);
        $this->boot();
        $this->logs = new TestHandler();
        $logger = static::getContainer()->get(LoggerInterface::class);
        self::assertInstanceOf(Logger::class, $logger);
        $logger->pushHandler($this->logs);
    }

    private function nominal(): void
    {
        $this->configure($this->api, $this->old, $this->new, $this->identity);
    }

    /** @return array{0: int, 1: mixed} */
    private function call(string $path, ?string $secret, string $body): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];
        [$status, $json] = $this->api('POST', $path, null, $body, $headers);

        return [$status, $json];
    }

    private function notifications(?string $secret, ?string $body = null): array
    {
        return $this->call('/internal/notifications', $secret, $body ?? sprintf(
            '{"eventId":"%s","type":"board_invite","actorId":null,"recipientIds":[999999],"message":"x"}',
            sprintf('%s-%s-4%s-8%s-%s', bin2hex(random_bytes(4)), bin2hex(random_bytes(2)), substr(bin2hex(random_bytes(2)), 1), substr(bin2hex(random_bytes(2)), 1), bin2hex(random_bytes(6))),
        ));
    }

    /** @return list<string> */
    private function errors(): array
    {
        $out = [];
        foreach ($this->logs?->getRecords() ?? [] as $record) {
            if ($record['level'] >= 400) {
                $out[] = $record['message'].' '.json_encode([$record['context'], $record['extra']]);
            }
        }

        return $out;
    }

    #[TestDox('SC-NOTIF-038 — les deux secrets du board sont acceptés sur /internal/notifications, les autres non')]
    public function testBothBoardSecretsAccepted(): void
    {
        $this->nominal();
        self::assertSame(self::ACCEPTED, $this->notifications($this->old), 'ancien');
        self::assertSame(self::ACCEPTED, $this->notifications($this->new), 'nouveau');
        foreach (['aléatoire' => self::fresh('x'), 'vide' => '', 'absent' => null, 'INTERNAL_API_SECRET' => $this->api, 'INTERNAL_SECRET_IDENTITY_TO_BOARD' => $this->identity] as $label => $secret) {
            self::assertSame(self::DENIED, $this->notifications($secret), $label);
        }
        self::assertSame([], $this->errors(), 'configuration valide : aucune erreur');
    }

    #[TestDox('SC-NOTIF-038 — sonde sans écriture : {} avec le nouveau secret → 400 eventId obligatoire')]
    public function testProbeWithNewSecret(): void
    {
        $this->nominal();
        $before = $this->fingerprint();
        self::assertSame([400, ['error' => 'Le champ "eventId" est obligatoire.']], $this->notifications($this->new, '{}'));
        self::assertSame($before, $this->fingerprint());
    }

    /** @return iterable<string, array{string, string}> */
    public static function otherEndpoints(): iterable
    {
        yield 'miniature' => ['/internal/attachments/999999/thumbnail', ''];
        yield 'inspection du stockage' => ['/internal/storage/inspect', '{"keys":["a"]}'];
        yield 'libération du stockage' => ['/internal/storage/release', '{}'];
        yield 'claim' => ['/internal/invitations/claim', '{"eventId":"0b7c1e9a-3f5d-4c2b-9a51-6f0e2d8c4a17","userId":999999,"email":"personne@exemple.test"}'];
    }

    #[TestDox('SC-NOTIF-038 — $path refuse le nouveau secret')]
    #[DataProvider('otherEndpoints')]
    public function testOtherEndpointsRefuseNewSecret(string $path, string $body): void
    {
        $this->nominal();
        // Témoin : la route existe (l'ancien secret, ou celui d'identity, n'y est pas refusé).
        $legitimate = '/internal/invitations/claim' === $path ? $this->api : $this->old;
        [$status] = $this->call($path, $legitimate, $body);
        self::assertNotSame(401, $status, 'témoin');
        self::assertSame(self::DENIED, $this->call($path, $this->new, $body));
    }

    /** @return iterable<string, array{?string}> */
    public static function absentValues(): iterable
    {
        yield 'vide' => [''];
        yield 'non posée' => [null];
    }

    #[TestDox('SC-NOTIF-038 — nouveau secret vide ou non posé : ancien seul accepté, sans ERROR')]
    #[DataProvider('absentValues')]
    public function testEmptyNewSecretIgnored(?string $value): void
    {
        $this->configure($this->api, $this->old, $value, $this->identity);
        self::assertSame(self::ACCEPTED, $this->notifications($this->old));
        self::assertSame(self::DENIED, $this->notifications(''));
        self::assertSame(self::DENIED, $this->notifications($this->new));
        self::assertSame([], $this->errors());
    }

    #[TestDox('SC-NOTIF-038 — nouveau secret égal à l\'ancien : 401 et ERROR sans valeur')]
    public function testEqualBoardSecrets(): void
    {
        $this->configure($this->api, $this->old, $this->old, $this->identity);
        self::assertSame(self::DENIED, $this->notifications($this->old));
        self::assertNotEmpty($this->errors(), 'journal ERROR attendu');
        self::assertStringNotContainsString($this->old, implode("\n", $this->errors()));
    }

    /** @return iterable<string, array{string}> */
    public static function identitySecrets(): iterable
    {
        yield 'INTERNAL_API_SECRET' => ['api'];
        yield 'INTERNAL_SECRET_IDENTITY_TO_BOARD' => ['identity'];
    }

    #[TestDox('SC-NOTIF-038 — nouveau secret égal à un secret d\'identity : valeur refusée, ERROR sans valeur')]
    #[DataProvider('identitySecrets')]
    public function testNewSecretEqualToIdentitySecret(string $which): void
    {
        $same = $this->$which;
        $this->configure($this->api, $this->old, $same, $this->identity);
        self::assertSame(self::DENIED, $this->notifications($same));
        self::assertNotEmpty($this->errors(), 'journal ERROR attendu');
        self::assertStringNotContainsString($same, implode("\n", $this->errors()));
    }
}
