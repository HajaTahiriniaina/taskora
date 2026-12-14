<?php

namespace App\Tests\Controller;

use App\Storage\FileStorage;
use App\Tests\Support\ApiTestCase;
use App\Tests\Support\ReleasableFileStorage;
use Monolog\Handler\TestHandler;
use Monolog\Logger;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;
use Psr\Log\LoggerInterface;

/**
 * SC-TRASH-017 (T5) — POST /internal/storage/release : contrat symfony.internal.yaml
 * (releaseStorageKeys). Secret INTERNAL_SECRET_BOARD_TO_SYMFONY seul, contrôlé avant le corps ; 400
 * exacts ; clés dédoublonnées, supprimées par lots de 1 000 ; reçu internal_event_receipt écrit
 * APRÈS la suppression de toutes les clés ; rejeu → 200 sans appel au stockage ; erreur du stockage
 * → 500 sans reçu (le rejeu suivant supprime) ; clés dangereuses ignorées et comptées ; aucune clé
 * dans un journal. Stockage factice (ReleasableFileStorage), aucun réseau, secrets factices.
 */
final class InternalStorageReleaseTest extends ApiTestCase
{
    private const DENIED = ['error' => 'Accès interne refusé.'];
    private const EVENT = '6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706';
    private const PNG = '2026/12/0123456789abcdef0123456789abcdef.png';
    private const PDF = '2026/12/fedcba9876543210fedcba9876543210/rapport.pdf';
    private const OLD_KEY = 'anciennes-cles/sans-motif.bin';

    private ReleasableFileStorage $storage;
    private TestHandler $logs;

    protected function setUp(): void
    {
        parent::setUp();
        $this->fixture();
    }

    /** Stockage factice et journal ; à rappeler après chaque boot() (le noyau est recréé). */
    private function fixture(): void
    {
        $this->storage = new ReleasableFileStorage();
        static::getContainer()->set(FileStorage::class, $this->storage);
        $this->logs = new TestHandler();
        $logger = static::getContainer()->get(LoggerInterface::class);
        self::assertInstanceOf(Logger::class, $logger);
        $logger->pushHandler($this->logs);
    }

    /** @return array{0: int, 1: mixed, 2: string} */
    private function release(?string $body, ?string $secret = self::BOARD_SECRET): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];

        return $this->api('POST', '/internal/storage/release', null, $body, $headers);
    }

    /** @param list<mixed> $keys */
    private static function body(array $keys, string $eventId = self::EVENT): string
    {
        return json_encode(['eventId' => $eventId, 'keys' => $keys], JSON_THROW_ON_ERROR | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    }

    /** @return list<string> */
    private static function manyKeys(int $n): array
    {
        return array_map(static fn (int $i) => sprintf('2026/12/%032x.png', $i), range(1, $n));
    }

    private function rawBody(): string
    {
        return (string) $this->client->getResponse()->getContent();
    }

    private function receipts(?string $eventId = self::EVENT): int
    {
        return $this->countSql('SELECT COUNT(*) FROM internal_event_receipt WHERE event_id = ?', [$eventId]);
    }

    /** Tout ce que le journal a reçu (message, contexte, extra), sans filtre de niveau. */
    private function journal(): string
    {
        $out = '';
        foreach ($this->logs->getRecords() as $record) {
            $out .= $record['level_name'].' '.$record['message']."\n".json_encode([$record['context'], $record['extra']])."\n";
        }

        return $out;
    }

    /** @return list<string> messages de niveau ERROR ou plus */
    private function errors(): array
    {
        $out = [];
        foreach ($this->logs->getRecords() as $record) {
            if ($record['level'] >= 400) {
                $out[] = (string) $record['message'];
            }
        }

        return $out;
    }

    private function assertNoKeyInJournal(): void
    {
        $journal = $this->journal();
        foreach (['2026/12/', 'rapport.pdf', 'sans-motif', 'SENTINELLE', 't5-secret'] as $needle) {
            self::assertStringNotContainsString($needle, $journal);
        }
    }

    // ------------------------------------------------------------------ nominal

    #[TestDox('SC-TRASH-017 — 200 {released, skipped} : deux clés supprimées, reçu écrit (type StorageKeysReleased)')]
    public function testReleasesAndRecordsReceipt(): void
    {
        [$status, $json, $type] = $this->release(self::body([self::PNG, self::PDF]));
        self::assertSame(200, $status, $this->rawBody());
        self::assertStringContainsString('application/json', $type);
        self::assertSame(['released' => 2, 'skipped' => 0], $json);
        self::assertSame('{"released":2,"skipped":0}', $this->rawBody());
        self::assertSame([[self::PNG, self::PDF]], $this->storage->batches);
        self::assertSame(1, $this->receipts());
        self::assertSame('StorageKeysReleased', $this->em->getConnection()->fetchOne('SELECT type FROM internal_event_receipt WHERE event_id = ?', [self::EVENT]));
        self::assertSame(0, $this->storage->otherCalls);
    }

    #[TestDox('SC-TRASH-017 — les doublons sont admis et dédoublonnés : released compte les clés distinctes, ordre de première occurrence')]
    public function testDuplicatesAreDeduplicated(): void
    {
        [$status, $json] = $this->release(self::body([self::PDF, self::PNG, self::PDF, self::PNG, self::PDF]));
        self::assertSame([200, ['released' => 2, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([self::PDF, self::PNG], $this->storage->deleted());
    }

    #[TestDox('SC-TRASH-017 — 2 500 clés distinctes : lots de 1 000, 1 000 et 500, released = 2 500')]
    public function testBatchesOfOneThousand(): void
    {
        $keys = self::manyKeys(2500);
        [$status, $json] = $this->release(self::body($keys));
        self::assertSame([200, ['released' => 2500, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([1000, 1000, 500], $this->storage->batchSizes());
        self::assertSame($keys, $this->storage->deleted());
    }

    #[TestDox('SC-TRASH-017 — 5 000 clés (maximum) : cinq lots de 1 000, 200')]
    public function testMaximumKeys(): void
    {
        [$status, $json] = $this->release(self::body(self::manyKeys(5000)));
        self::assertSame([200, ['released' => 5000, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([1000, 1000, 1000, 1000, 1000], $this->storage->batchSizes());
    }

    #[TestDox('SC-TRASH-017 — une clé de 255 caractères non ASCII est acceptée (mb_strlen), un UUID en majuscules aussi')]
    public function testLimitsAccepted(): void
    {
        $long = str_repeat('é', 255);
        [$status, $json] = $this->release(self::body([$long], strtoupper(self::EVENT)));
        self::assertSame([200, ['released' => 1, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([$long], $this->storage->deleted());
    }

    #[TestDox('SC-TRASH-017 — clé hors Uploads::KEY_PATTERN : supprimée comme les autres (parité avec Uploads::deleteKeys, H3-T5)')]
    public function testKeyOutsidePatternIsDeleted(): void
    {
        [$status, $json] = $this->release(self::body([self::OLD_KEY, self::PNG]));
        self::assertSame([200, ['released' => 2, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([self::OLD_KEY, self::PNG], $this->storage->deleted());
    }

    // ------------------------------------------------------------------ clés dangereuses

    /** @return iterable<string, array{0: string}> */
    public static function dangerousKeys(): iterable
    {
        yield 'octet nul' => ["2026/12/a\0b.png"];
        yield 'caractère de contrôle U+001F' => ["2026/12/a\x1Fb.png"];
        yield 'retour à la ligne' => ["2026/12/a\nb.png"];
        yield 'U+007F' => ["2026/12/a\x7Fb.png"];
        yield 'antislash' => ['2026\\12\\a.png'];
        yield 'slash initial' => ['/etc/passwd'];
        yield 'segment ..' => ['2026/12/../../secret.png'];
        yield 'segment . au milieu' => ['2026/./12/a.png'];
        yield 'clé réduite à ..' => ['..'];
        yield 'clé réduite à .' => ['.'];
        yield 'segment .. final' => ['2026/12/..'];
    }

    #[DataProvider('dangerousKeys')]
    #[TestDox('SC-TRASH-017 — clé dangereuse comme chemin de fichier : non supprimée, comptée dans skipped, les autres sont supprimées')]
    public function testDangerousKeySkipped(string $dangerous): void
    {
        [$status, $json] = $this->release(self::body([self::PNG, $dangerous, self::PDF]));
        self::assertSame([200, ['released' => 2, 'skipped' => 1]], [$status, $json], $this->rawBody());
        self::assertSame([self::PNG, self::PDF], $this->storage->deleted());
        self::assertSame(1, $this->receipts());
        self::assertNoKeyInJournal();
        self::assertStringContainsString('WARNING', $this->journal());
    }

    #[TestDox('SC-TRASH-017 — clés dangereuses répétées : skipped compte les clés distinctes ignorées')]
    public function testDangerousKeysCountedOnce(): void
    {
        [$status, $json] = $this->release(self::body(['../x', '../x', '/y', self::PNG]));
        self::assertSame([200, ['released' => 1, 'skipped' => 2]], [$status, $json], $this->rawBody());
        self::assertSame([self::PNG], $this->storage->deleted());
    }

    #[TestDox('SC-TRASH-017 — que des clés dangereuses : 200 released 0, aucun appel au stockage, reçu écrit')]
    public function testOnlyDangerousKeys(): void
    {
        [$status, $json] = $this->release(self::body(['../x']));
        self::assertSame([200, ['released' => 0, 'skipped' => 1]], [$status, $json], $this->rawBody());
        self::assertSame([], $this->storage->batches);
        self::assertSame(1, $this->receipts());
    }

    // ------------------------------------------------------------------ idempotence

    #[TestDox('SC-TRASH-017 — rejeu du même eventId : 200 {released 0, skipped 0}, aucun nouvel appel au stockage')]
    public function testReplayDoesNotTouchStorage(): void
    {
        $body = self::body([self::PNG, self::PDF]);
        self::assertSame([200, ['released' => 2, 'skipped' => 0]], array_slice($this->release($body), 0, 2));
        $calls = $this->storage->batches;
        [$status, $json] = $this->release($body);
        self::assertSame([200, ['released' => 0, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame($calls, $this->storage->batches);
        self::assertSame(1, $this->receipts());
    }

    #[TestDox('SC-TRASH-017 — un autre eventId n\'est pas un rejeu : les mêmes clés sont supprimées de nouveau (objet absent = succès)')]
    public function testOtherEventIsNotAReplay(): void
    {
        $this->release(self::body([self::PNG]));
        [$status, $json] = $this->release(self::body([self::PNG], '11111111-2222-4333-8444-555555555555'));
        self::assertSame([200, ['released' => 1, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([[self::PNG], [self::PNG]], $this->storage->batches);
        self::assertSame(2, $this->countSql('SELECT COUNT(*) FROM internal_event_receipt'));
    }

    #[TestDox('SC-TRASH-017 — le reçu est écrit APRÈS la suppression de tous les lots (aucun reçu avant ni pendant)')]
    public function testReceiptWrittenAfterAllDeletions(): void
    {
        $seen = [];
        $this->storage->beforeBatch = function (int $n) use (&$seen): void {
            $seen[$n] = $this->receipts();
        };
        [$status] = $this->release(self::body(self::manyKeys(2500)));
        self::assertSame(200, $status, $this->rawBody());
        self::assertSame([1 => 0, 2 => 0, 3 => 0], $seen);
        self::assertSame(1, $this->receipts());
    }

    #[TestDox('SC-TRASH-017 — erreur du stockage au 2e lot : 500 « Erreur interne du serveur. », aucun reçu ; le rejeu suivant supprime tout')]
    public function testStorageErrorLeavesNoReceiptAndReplayDeletes(): void
    {
        $keys = self::manyKeys(2500);
        $this->storage->failOnBatch = 2;
        [$status, $json, $type] = $this->release(self::body($keys));
        self::assertSame([500, ['error' => 'Erreur interne du serveur.']], [$status, $json], $this->rawBody());
        self::assertStringContainsString('application/json', $type);
        self::assertSame([1000, 1000], $this->storage->batchSizes(), 'le 1er lot est passé, le 2e a échoué, le 3e n\'est pas tenté');
        self::assertSame(0, $this->receipts(), 'aucun reçu après un échec');
        $raw = $this->rawBody();
        self::assertStringNotContainsString('SENTINELLE', $raw);
        self::assertStringNotContainsString('RuntimeException', $raw);
        self::assertStringNotContainsString('2026/12/', $raw);
        self::assertNotSame([], $this->errors(), 'l\'échec est journalisé en ERROR');
        self::assertNoKeyInJournal();

        $this->storage->failOnBatch = null;
        $this->storage->batches = [];
        [$status, $json] = $this->release(self::body($keys));
        self::assertSame([200, ['released' => 2500, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame([1000, 1000, 500], $this->storage->batchSizes());
        self::assertSame(1, $this->receipts());
    }

    #[TestDox('SC-TRASH-017 — deux livraisons simultanées du même eventId : reçu déjà écrit pendant la suppression → 200 quand même, aucun ERROR')]
    public function testConcurrentDeliverySameEvent(): void
    {
        $this->storage->beforeBatch = function (): void {
            // l'autre livraison a validé son reçu pendant que celle-ci supprimait
            $this->em->getConnection()->executeStatement(
                "INSERT INTO internal_event_receipt (event_id, type, received_at) VALUES (?, 'StorageKeysReleased', NOW())",
                [self::EVENT]
            );
        };
        [$status, $json] = $this->release(self::body([self::PNG]));
        self::assertSame([200, ['released' => 1, 'skipped' => 0]], [$status, $json], $this->rawBody());
        self::assertSame(1, $this->receipts());
        self::assertSame([], $this->errors());
    }

    // ------------------------------------------------------------------ secrets (U12)

    /** @return iterable<string, array{0: ?string}> */
    public static function wrongSecrets(): iterable
    {
        yield 'INTERNAL_API_SECRET (identity)' => [self::IDENTITY_SECRET];
        yield 'secret aléatoire' => ['aleatoire-0123456789abcdef0123456789abcdef'];
        yield 'secret vide' => [''];
        yield 'secret absent' => [null];
    }

    #[DataProvider('wrongSecrets')]
    #[TestDox('SC-TRASH-017 — mauvais secret → 401 « Accès interne refusé. », aucun appel au stockage, aucun reçu')]
    public function testWrongSecretDenied(?string $secret): void
    {
        self::assertSame([401, self::DENIED], array_slice($this->release(self::body([self::PNG]), $secret), 0, 2));
        self::assertSame([], $this->storage->batches);
        self::assertSame(0, $this->receipts());
    }

    #[TestDox('SC-TRASH-017 — INTERNAL_SECRET_IDENTITY_TO_BOARD → 401 ; le secret de board reste accepté')]
    public function testIdentityClaimSecretDenied(): void
    {
        $claim = 'test-identity-claim-0123456789abcdef01';
        $this->setSecrets(self::IDENTITY_SECRET, self::BOARD_SECRET, $claim);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->release(self::body([self::PNG]), $claim), 0, 2));
        self::assertSame([], $this->storage->batches);
        self::assertSame(200, $this->release(self::body([self::PNG]))[0]);
    }

    #[TestDox('SC-TRASH-017 — secret serveur vide, ou égal à celui d\'identity → 401 même avec le bon en-tête')]
    public function testMisconfiguredSecretsDenied(): void
    {
        $this->setSecrets(self::IDENTITY_SECRET, '');
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->release(self::body([self::PNG]), ''), 0, 2));
        $this->setSecrets(self::BOARD_SECRET, self::BOARD_SECRET);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->release(self::body([self::PNG])), 0, 2));
        self::assertSame([], $this->storage->batches);
    }

    #[TestDox('SC-TRASH-017 — un JWT valide seul ne donne jamais accès à la route interne')]
    public function testJwtAloneDenied(): void
    {
        $alice = $this->user('alice@exemple.test', 'Alice Martin');
        $this->em->flush();
        [$status, $json] = $this->api('POST', '/internal/storage/release', $alice, self::body([self::PNG]));
        self::assertSame([401, self::DENIED], [$status, $json]);
        self::assertSame([], $this->storage->batches);
    }

    #[TestDox('SC-TRASH-017 — le secret est vérifié avant le corps : corps invalide sans secret → 401, pas 400')]
    public function testSecretCheckedBeforeBody(): void
    {
        self::assertSame([401, self::DENIED], array_slice($this->release('{', null), 0, 2));
        self::assertSame([401, self::DENIED], array_slice($this->release('{}', self::IDENTITY_SECRET), 0, 2));
    }

    // ------------------------------------------------------------------ 400

    /** @return iterable<string, array{0: string, 1: string}> */
    public static function badBodies(): iterable
    {
        $e = self::EVENT;
        $k = '["'.self::PNG.'"]';
        yield 'non JSON' => ['{', 'JSON invalide.'];
        yield 'chaîne JSON' => ['"x"', 'JSON invalide.'];
        yield 'nombre JSON' => ['42', 'JSON invalide.'];
        yield 'liste JSON' => ['["a"]', 'JSON invalide.'];
        yield 'corps vide' => ['', 'JSON invalide.'];
        yield 'champ inconnu' => ['{"eventId":"'.$e.'","keys":'.$k.',"extra":1}', 'Le champ "extra" est inconnu.'];
        yield 'eventId absent' => ['{"keys":'.$k.'}', 'Le champ "eventId" est obligatoire.'];
        yield 'eventId null' => ['{"eventId":null,"keys":'.$k.'}', 'Le champ "eventId" est obligatoire.'];
        yield 'eventId nombre' => ['{"eventId":42,"keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'eventId texte libre' => ['{"eventId":"pas-un-uuid","keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'eventId sans tirets' => ['{"eventId":"6f1d2c3b4a594e7f8d6c5b4a39281706","keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'eventId non hexadécimal' => ['{"eventId":"6f1d2c3b-4a59-4e7f-8d6c-5b4a3928170g","keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'eventId avec espace final' => ['{"eventId":"'.$e.' ","keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'eventId avec saut de ligne final' => ['{"eventId":"'.$e.'\n","keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'eventId liste' => ['{"eventId":["'.$e.'"],"keys":'.$k.'}', 'Le champ "eventId" est invalide.'];
        yield 'keys absent' => ['{"eventId":"'.$e.'"}', 'Le champ "keys" est obligatoire.'];
        yield 'keys null' => ['{"eventId":"'.$e.'","keys":null}', 'Le champ "keys" est obligatoire.'];
        yield 'keys chaîne' => ['{"eventId":"'.$e.'","keys":"'.self::PNG.'"}', 'Le champ "keys" est invalide.'];
        yield 'keys objet' => ['{"eventId":"'.$e.'","keys":{"0":"'.self::PNG.'"}}', 'Le champ "keys" est invalide.'];
        yield 'keys liste vide' => ['{"eventId":"'.$e.'","keys":[]}', 'Le champ "keys" est invalide.'];
        yield 'élément nombre' => ['{"eventId":"'.$e.'","keys":[1]}', 'Le champ "keys" est invalide.'];
        yield 'élément null' => ['{"eventId":"'.$e.'","keys":[null]}', 'Le champ "keys" est invalide.'];
        yield 'élément liste' => ['{"eventId":"'.$e.'","keys":[["a"]]}', 'Le champ "keys" est invalide.'];
        yield 'élément chaîne vide' => ['{"eventId":"'.$e.'","keys":[""]}', 'Le champ "keys" est invalide.'];
        yield 'élément de 256 caractères' => [self::body([str_repeat('a', 256)]), 'Le champ "keys" est invalide.'];
        yield 'élément de 256 caractères non ASCII' => [self::body([str_repeat('é', 256)]), 'Le champ "keys" est invalide.'];
        yield '5 001 clés' => [self::body(self::manyKeys(5001)), 'Le champ "keys" est invalide.'];
        yield '5 001 éléments dont des doublons' => [self::body(array_fill(0, 5001, self::PNG)), 'Le champ "keys" est invalide.'];
    }

    #[DataProvider('badBodies')]
    #[TestDox('SC-TRASH-017 — corps invalide → 400 exact, aucun appel au stockage, aucun reçu')]
    public function testBadBodies(string $body, string $message): void
    {
        $before = $this->fingerprint();
        [$status, $json, $type] = $this->release($body);
        self::assertSame([400, ['error' => $message]], [$status, $json], $this->rawBody());
        self::assertStringContainsString('application/json', $type);
        self::assertSame([], $this->storage->batches);
        self::assertSame($before, $this->fingerprint());
    }

    // ------------------------------------------------------------------ journaux, méthode

    #[TestDox('SC-TRASH-017 — aucune clé ni nom de fichier dans le journal, en succès comme en rejeu, en échec comme en clé ignorée')]
    public function testNoKeyInAnyLog(): void
    {
        $this->release(self::body([self::PNG, self::PDF, self::OLD_KEY, '../dangereuse']));
        $this->release(self::body([self::PNG, self::PDF, self::OLD_KEY, '../dangereuse']));
        $this->storage->failOnBatch = 1;
        $this->release(self::body([self::PNG], '22222222-3333-4444-8555-666666666666'));
        self::assertNoKeyInJournal();
        self::assertStringNotContainsString('dangereuse', $this->journal());
        self::assertNotSame('', $this->journal(), 'la libération journalise au moins un nombre');
    }

    #[TestDox('SC-TRASH-017 — GET refusé (POST seul) : aucun appel au stockage')]
    public function testOnlyPost(): void
    {
        [$status] = $this->api('GET', '/internal/storage/release', null, null, ['X-Internal-Secret' => self::BOARD_SECRET]);
        self::assertContains($status, [404, 405]);
        self::assertSame([], $this->storage->batches);
        self::assertSame(200, $this->release(self::body([self::PNG]))[0], 'POST reste la seule méthode servie');
    }
}
