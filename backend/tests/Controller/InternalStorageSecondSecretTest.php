<?php

namespace App\Tests\Controller;

use App\Entity\Attachment;
use App\Entity\BoardList;
use App\Entity\Card;
use App\Storage\FileStorage;
use App\Tests\Support\ApiTestCase;
use App\Tests\Support\InspectableFileStorage;
use App\Tests\Support\RecordingFileStorage;
use App\Tests\Support\ReleasableFileStorage;
use Monolog\Handler\TestHandler;
use Monolog\Logger;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;
use Psr\Log\LoggerInterface;

/**
 * SC-ATTACH-068 (critique) — /internal/storage/inspect, /internal/storage/release et
 * /internal/attachments/{id}/thumbnail acceptent INTERNAL_SECRET_BOARD_TO_SYMFONY ou
 * INTERNAL_SECRET_BOARD_TO_ATTACHMENT (transition T4), et eux seuls. Nouveau vide → ancien seul ;
 * ancien vide → nouveau seul ; valeurs égales → 401 et ERROR ; nouveau égal à un secret d'identity ou
 * de notification → ignoré avec ERROR, l'ancien reste accepté. Aucune valeur journalisée. Valeurs
 * factices générées à l'exécution.
 */
final class InternalStorageSecondSecretTest extends ApiTestCase
{
    private const DENIED = [401, ['error' => 'Accès interne refusé.']];
    private const NEW = 'INTERNAL_SECRET_BOARD_TO_ATTACHMENT';
    private const NOTIF = 'INTERNAL_SECRET_BOARD_TO_NOTIFICATION';

    /** Sondes sans effet : la réponse attendue prouve que le secret a été accepté. */
    private const PROBES = [
        'inspect' => ['/internal/storage/inspect', '{}', [400, ['error' => 'Le champ "keys" est obligatoire.']]],
        'release' => ['/internal/storage/release', '{}', [400, ['error' => 'Le champ "eventId" est obligatoire.']]],
        'thumbnail' => ['/internal/attachments/999999/thumbnail', '', [404, ['error' => 'Ressource introuvable.']]],
    ];

    /** @var array<string, ?string> */
    private array $previousEnv = [];
    private ?TestHandler $logs = null;
    private string $api;
    private string $identity;
    private string $old;
    private string $new;
    private string $notification;

    protected function setUp(): void
    {
        foreach ([self::NEW, self::NOTIF] as $name) {
            $this->previousEnv[$name] = $_SERVER[$name] ?? null;
        }
        parent::setUp();
        $this->api = self::fresh('api');
        $this->identity = self::fresh('itb');
        $this->old = self::fresh('b2s');
        $this->new = self::fresh('b2a');
        $this->notification = self::fresh('b2n');
    }

    protected function tearDown(): void
    {
        foreach ($this->previousEnv as $name => $value) {
            self::put($name, $value);
        }
        parent::tearDown();
    }

    private static function fresh(string $prefix): string
    {
        return $prefix.'-'.bin2hex(random_bytes(16));
    }

    private static function put(string $name, ?string $value): void
    {
        if (null === $value) {
            unset($_SERVER[$name], $_ENV[$name]);
            putenv($name);
        } else {
            $_SERVER[$name] = $_ENV[$name] = $value;
            putenv($name.'='.$value);
        }
    }

    private function configure(?string $old, ?string $new): void
    {
        $this->setSecrets($this->api, $old, $this->identity);
        self::put(self::NOTIF, $this->notification);
        self::put(self::NEW, $new);
        $this->boot();
        $this->logs = new TestHandler();
        $logger = static::getContainer()->get(LoggerInterface::class);
        self::assertInstanceOf(Logger::class, $logger);
        $logger->pushHandler($this->logs);
    }

    private function nominal(): void
    {
        $this->configure($this->old, $this->new);
    }

    /** @return array{0: int, 1: mixed} */
    private function call(string $path, ?string $secret, string $body): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];
        [$status, $json] = $this->api('POST', $path, null, $body, $headers);

        return [$status, $json];
    }

    /** @return array{0: int, 1: mixed} */
    private function probe(string $endpoint, ?string $secret): array
    {
        [$path, $body] = self::PROBES[$endpoint];

        return $this->call($path, $secret, $body);
    }

    private function assertAccepted(?string $secret, string $label): void
    {
        foreach (self::PROBES as $endpoint => [, , $expected]) {
            self::assertSame($expected, $this->probe($endpoint, $secret), "$label sur $endpoint");
        }
    }

    private function assertDenied(?string $secret, string $label): void
    {
        foreach (array_keys(self::PROBES) as $endpoint) {
            self::assertSame(self::DENIED, $this->probe($endpoint, $secret), "$label sur $endpoint");
        }
    }

    /** @return list<string> enregistrements du niveau demandé au moins */
    private function records(int $level = 0): array
    {
        $out = [];
        foreach ($this->logs?->getRecords() ?? [] as $record) {
            if ($record['level'] >= $level) {
                $out[] = $record['message'].' '.json_encode([$record['context'], $record['extra']]);
            }
        }

        return $out;
    }

    /** @return list<string> */
    private function errors(): array
    {
        return $this->records(400);
    }

    private function assertNoSecretLogged(): void
    {
        $all = implode("\n", $this->records());
        foreach (['api', 'identity', 'old', 'new', 'notification'] as $name) {
            self::assertStringNotContainsString($this->$name, $all, "secret $name journalisé");
        }
    }

    // ------------------------------------------------------------------ configuration valide

    #[TestDox('SC-ATTACH-068 — ancien et nouveau secret acceptés sur les trois endpoints de stockage, les autres non')]
    public function testBothBoardSecretsAccepted(): void
    {
        $this->nominal();
        $this->assertAccepted($this->old, 'ancien');
        $this->assertAccepted($this->new, 'nouveau');
        foreach ([
            'aléatoire' => self::fresh('x'),
            'vide' => '',
            'absent' => null,
            'INTERNAL_API_SECRET' => $this->api,
            'INTERNAL_SECRET_IDENTITY_TO_BOARD' => $this->identity,
            self::NOTIF => $this->notification,
        ] as $label => $secret) {
            $this->assertDenied($secret, $label);
        }
        self::assertSame([], $this->errors(), 'configuration valide : aucune erreur');
        $this->assertNoSecretLogged();
    }

    #[TestDox('SC-ATTACH-068 — inspect avec le nouveau secret : 200 et le type du stockage')]
    public function testInspectWithNewSecret(): void
    {
        $this->nominal();
        $key = '2026/12/0123456789abcdef0123456789abcdef.png';
        $storage = new InspectableFileStorage();
        $storage->objects = [$key => ['type' => 'image/png', 'size' => 48213]];
        static::getContainer()->set(FileStorage::class, $storage);

        self::assertSame(
            [200, ['objects' => [$key => ['type' => 'image/png', 'size' => 48213]]]],
            $this->call('/internal/storage/inspect', $this->new, json_encode(['keys' => [$key]], JSON_THROW_ON_ERROR)),
        );
    }

    #[TestDox('SC-ATTACH-068 — release avec le nouveau secret : 200 et objet supprimé')]
    public function testReleaseWithNewSecret(): void
    {
        $this->nominal();
        $storage = new ReleasableFileStorage();
        static::getContainer()->set(FileStorage::class, $storage);
        $key = '2026/12/0123456789abcdef0123456789abcdef.png';

        self::assertSame(
            [200, ['released' => 1, 'skipped' => 0]],
            $this->call('/internal/storage/release', $this->new, json_encode(['eventId' => '6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706', 'keys' => [$key]], JSON_THROW_ON_ERROR)),
        );
        self::assertSame([$key], $storage->deleted());
    }

    #[TestDox('SC-ATTACH-068 — thumbnail avec le nouveau secret : 200 sur une pièce jointe existante')]
    public function testThumbnailWithNewSecret(): void
    {
        $this->nominal();
        static::getContainer()->set(FileStorage::class, new RecordingFileStorage());
        $alice = $this->user('alice@exemple.test', 'Alice Martin');
        $board = $this->board($alice, 'Lancement produit');
        $list = new BoardList($board, 'À faire', 0);
        $card = new Card($list, 'Carte', 0, $alice, 1);
        $pdf = new Attachment($card, $alice, 'notes.pdf', '2026/12/'.str_repeat('b2', 16).'/notes.pdf', 'application/pdf', 4096);
        foreach ([$list, $card, $pdf] as $entity) {
            $this->em->persist($entity);
        }
        $this->em->flush();

        self::assertSame([200, ['thumbKey' => null]], $this->call('/internal/attachments/'.$pdf->getId().'/thumbnail', $this->new, ''));
    }

    // ------------------------------------------------------------------ les autres endpoints

    /** @return iterable<string, array{string, string}> */
    public static function otherEndpoints(): iterable
    {
        yield 'notifications' => ['/internal/notifications', '{}'];
        yield 'claim' => ['/internal/invitations/claim', '{"eventId":"0b7c1e9a-3f5d-4c2b-9a51-6f0e2d8c4a17","userId":999999,"email":"personne@exemple.test"}'];
    }

    #[TestDox('SC-ATTACH-068 — $path refuse le nouveau secret de stockage')]
    #[DataProvider('otherEndpoints')]
    public function testOtherEndpointsRefuseNewSecret(string $path, string $body): void
    {
        $this->nominal();
        // Témoin : la route existe (son secret légitime n'y est pas refusé).
        $legitimate = '/internal/invitations/claim' === $path ? $this->api : $this->old;
        [$status] = $this->call($path, $legitimate, $body);
        self::assertNotSame(401, $status, 'témoin');
        self::assertSame(self::DENIED, $this->call($path, $this->new, $body));
    }

    // ------------------------------------------------------------------ valeurs vides

    /** @return iterable<string, array{?string}> */
    public static function absentValues(): iterable
    {
        yield 'vide' => [''];
        yield 'non posée' => [null];
    }

    #[TestDox('SC-ATTACH-068 — nouveau secret vide ou non posé : ancien seul accepté, sans ERROR')]
    #[DataProvider('absentValues')]
    public function testEmptyNewSecretIgnored(?string $value): void
    {
        $this->configure($this->old, $value);
        $this->assertAccepted($this->old, 'ancien');
        $this->assertDenied($this->new, 'nouveau non configuré');
        $this->assertDenied('', 'vide');
        self::assertSame([], $this->errors());
    }

    #[TestDox('SC-ATTACH-068 — ancien secret vide ou non posé : nouveau seul accepté')]
    #[DataProvider('absentValues')]
    public function testEmptyOldSecret(?string $value): void
    {
        $this->configure($value, $this->new);
        $this->assertAccepted($this->new, 'nouveau');
        $this->assertDenied($this->old, 'ancien non configuré');
        $this->assertDenied('', 'vide');
        $this->assertDenied(null, 'absent');
        $this->assertNoSecretLogged();
    }

    #[TestDox('SC-ATTACH-068 — les deux secrets vides : 401 pour tous')]
    public function testBothSecretsEmpty(): void
    {
        $this->configure('', '');
        $this->assertDenied('', 'vide');
        $this->assertDenied(null, 'absent');
        $this->assertDenied($this->new, 'nouveau non configuré');
    }

    // ------------------------------------------------------------------ collisions

    #[TestDox('SC-ATTACH-068 — nouveau secret égal à l\'ancien : 401 et ERROR sans valeur')]
    public function testEqualBoardSecrets(): void
    {
        $this->configure($this->old, $this->old);
        $this->assertDenied($this->old, 'valeur commune');
        self::assertNotEmpty($this->errors(), 'journal ERROR attendu');
        $this->assertNoSecretLogged();
    }

    /** @return iterable<string, array{string}> */
    public static function foreignSecrets(): iterable
    {
        yield 'INTERNAL_API_SECRET' => ['api'];
        yield 'INTERNAL_SECRET_IDENTITY_TO_BOARD' => ['identity'];
        yield 'INTERNAL_SECRET_BOARD_TO_NOTIFICATION' => ['notification'];
    }

    #[TestDox('SC-ATTACH-068 — nouveau secret égal à un secret d\'identity ou de notification : ignoré avec ERROR, ancien accepté')]
    #[DataProvider('foreignSecrets')]
    public function testNewSecretEqualToAnotherSecret(string $which): void
    {
        $same = $this->$which;
        $this->configure($this->old, $same);
        $this->assertDenied($same, 'valeur ignorée');
        self::assertNotEmpty($this->errors(), 'journal ERROR attendu');
        $this->assertAccepted($this->old, 'ancien');
        $this->assertNoSecretLogged();
    }
}
