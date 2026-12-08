<?php

namespace App\Tests\Controller;

use App\Entity\User;
use App\Storage\FileStorage;
use App\Tests\Support\ApiTestCase;
use App\Tests\Support\InspectableFileStorage;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;

/**
 * SC-COMMENT-023 (T4, U10, U12) — POST /internal/storage/inspect : contrat symfony.internal.yaml
 * (inspectStorageObjects). Secret INTERNAL_SECRET_BOARD_TO_SYMFONY seul, contrôlé avant le corps ;
 * 400 exacts ; une entrée par clé demandée, `null` pour une clé hors Uploads::KEY_PATTERN (sans appel
 * au stockage) ou un objet absent ; type et taille du stockage sans troncature ; erreur du stockage →
 * 500 pour toute la requête ; `objects` toujours un objet JSON ; lecture seule, sans aucun effet.
 * Stockage factice (InspectableFileStorage), aucun réseau, secrets factices, données synthétiques.
 */
final class InternalStorageInspectTest extends ApiTestCase
{
    private const DENIED = ['error' => 'Accès interne refusé.'];
    private const REQUIRED = ['error' => 'Le champ "keys" est obligatoire.'];
    private const INVALID = ['error' => 'Le champ "keys" est invalide.'];
    private const PNG = '2026/12/0123456789abcdef0123456789abcdef.png';
    private const PDF = '2026/12/fedcba9876543210fedcba9876543210/rapport.pdf';
    private const ABSENT = '2026/12/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/absent.pdf';

    private InspectableFileStorage $storage;
    private User $alice;

    protected function setUp(): void
    {
        parent::setUp();
        $this->fixture();
    }

    /** Stockage factice et données ; à rappeler après chaque boot() (le schéma est recréé). */
    private function fixture(): void
    {
        $this->storage = new InspectableFileStorage();
        $this->storage->objects = [
            self::PNG => ['type' => 'image/png', 'size' => 48213],
            self::PDF => ['type' => 'application/pdf', 'size' => 1234],
        ];
        static::getContainer()->set(FileStorage::class, $this->storage);
        $this->alice = $this->user('alice@exemple.test', 'Alice Martin');
        $this->board($this->alice, 'Lancement produit');
        $this->em->flush();
    }

    /** @return array{0: int, 1: mixed, 2: string} */
    private function inspect(?string $body, ?string $secret = self::BOARD_SECRET): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];

        return $this->api('POST', '/internal/storage/inspect', null, $body, $headers);
    }

    /** @param list<mixed> $keys */
    private static function keys(array $keys): string
    {
        return json_encode(['keys' => $keys], JSON_THROW_ON_ERROR | JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    }

    private function rawBody(): string
    {
        return (string) $this->client->getResponse()->getContent();
    }

    /** Schéma 200 du contrat : {objects: {clé: null | {type: string, size: int ≥ 0}}}, rien d'autre. */
    private function assertContract200(int $status, mixed $json, string $type): void
    {
        self::assertSame(200, $status, $this->rawBody());
        self::assertStringContainsString('application/json', $type);
        self::assertIsArray($json);
        self::assertSame(['objects'], array_keys($json));
        self::assertStringStartsWith('{"objects":{', $this->rawBody(), 'objects doit être un objet JSON');
        foreach ($json['objects'] as $entry) {
            if (null === $entry) {
                continue;
            }
            self::assertEqualsCanonicalizing(['type', 'size'], array_keys($entry));
            self::assertIsString($entry['type']);
            self::assertIsInt($entry['size']);
            self::assertGreaterThanOrEqual(0, $entry['size']);
        }
    }

    // ------------------------------------------------------------------ U12 : secrets

    #[TestDox('SC-COMMENT-023 — secret de board-service : 200, une entrée par clé, objet présent {type, size}, absent null')]
    public function testBoardSecretInspects(): void
    {
        [$status, $json, $type] = $this->inspect(self::keys([self::PNG, self::ABSENT, self::PDF]));
        $this->assertContract200($status, $json, $type);
        self::assertSame([
            self::PNG => ['type' => 'image/png', 'size' => 48213],
            self::ABSENT => null,
            self::PDF => ['type' => 'application/pdf', 'size' => 1234],
        ], $json['objects']);
        self::assertSame([self::PNG, self::ABSENT, self::PDF], $this->storage->infoCalls);
    }

    /** @return iterable<string, array{0: ?string}> */
    public static function wrongSecrets(): iterable
    {
        yield 'secret d\'identity (INTERNAL_API_SECRET)' => [self::IDENTITY_SECRET];
        yield 'secret aléatoire' => ['aleatoire-0123456789abcdef0123456789abcdef'];
        yield 'secret vide' => [''];
        yield 'secret absent' => [null];
    }

    #[DataProvider('wrongSecrets')]
    #[TestDox('SC-COMMENT-023 — U12 : mauvais secret → 401 « Accès interne refusé. », aucun appel au stockage')]
    public function testWrongSecretDenied(?string $secret): void
    {
        self::assertSame([401, self::DENIED], array_slice($this->inspect(self::keys([self::PNG]), $secret), 0, 2));
        self::assertSame([], $this->storage->infoCalls);
    }

    #[TestDox('SC-COMMENT-023 — U12 : INTERNAL_SECRET_IDENTITY_TO_BOARD → 401 ; le secret de board reste accepté')]
    public function testIdentityClaimSecretDenied(): void
    {
        $claim = 'test-identity-claim-0123456789abcdef01';
        $this->setSecrets(self::IDENTITY_SECRET, self::BOARD_SECRET, $claim);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->inspect(self::keys([self::PNG]), $claim), 0, 2));
        self::assertSame([], $this->storage->infoCalls);
        self::assertSame(200, $this->inspect(self::keys([self::PNG]))[0]);
    }

    #[TestDox('SC-COMMENT-023 — U12 : secrets égaux ou secret serveur vide → 401 même avec le bon en-tête')]
    public function testMisconfiguredSecretsDenied(): void
    {
        $this->setSecrets(self::BOARD_SECRET, self::BOARD_SECRET);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->inspect(self::keys([self::PNG])), 0, 2));
        $this->setSecrets(self::IDENTITY_SECRET, '');
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->inspect(self::keys([self::PNG]), ''), 0, 2));
        self::assertSame([], $this->storage->infoCalls);
    }

    #[TestDox('SC-COMMENT-023 — un JWT valide seul ne donne jamais accès à la route interne')]
    public function testJwtAloneDenied(): void
    {
        [$status, $json] = $this->api('POST', '/internal/storage/inspect', $this->alice, self::keys([self::PNG]));
        self::assertSame([401, self::DENIED], [$status, $json]);
        self::assertSame([], $this->storage->infoCalls);
    }

    #[TestDox('SC-COMMENT-023 — le secret est vérifié avant le corps : corps invalide sans secret → 401, pas 400')]
    public function testSecretCheckedBeforeBody(): void
    {
        self::assertSame([401, self::DENIED], array_slice($this->inspect('{', null), 0, 2));
        self::assertSame([401, self::DENIED], array_slice($this->inspect('{}', self::IDENTITY_SECRET), 0, 2));
    }

    // ------------------------------------------------------------------ 400

    /** @return iterable<string, array{0: string, 1: array{error: string}}> */
    public static function badBodies(): iterable
    {
        yield 'non JSON' => ['{', ['error' => 'JSON invalide.']];
        yield 'chaîne JSON' => ['"x"', ['error' => 'JSON invalide.']];
        yield 'nombre JSON' => ['42', ['error' => 'JSON invalide.']];
        yield 'liste JSON (pas un objet)' => ['["' . self::PNG . '"]', ['error' => 'JSON invalide.']];
        yield 'objet vide : keys absent' => ['{}', self::REQUIRED];
        yield 'keys null' => ['{"keys":null}', self::REQUIRED];
        yield 'keys chaîne' => ['{"keys":"' . self::PNG . '"}', self::INVALID];
        yield 'keys nombre' => ['{"keys":1}', self::INVALID];
        yield 'keys objet à clés textuelles' => ['{"keys":{"a":"' . self::PNG . '"}}', self::INVALID];
        yield 'keys objet à clés numériques (pas une liste JSON)' => ['{"keys":{"0":"' . self::PNG . '"}}', self::INVALID];
        yield 'keys liste vide' => ['{"keys":[]}', self::INVALID];
        yield 'élément nombre' => ['{"keys":[1]}', self::INVALID];
        yield 'élément null' => ['{"keys":[null]}', self::INVALID];
        yield 'élément liste' => ['{"keys":[["' . self::PNG . '"]]}', self::INVALID];
        yield 'élément booléen' => ['{"keys":[true]}', self::INVALID];
        yield 'élément chaîne vide' => ['{"keys":[""]}', self::INVALID];
        yield 'élément de 256 caractères' => [self::keys([str_repeat('a', 256)]), self::INVALID];
        yield 'élément de 256 caractères non ASCII' => [self::keys([str_repeat('é', 256)]), self::INVALID];
        yield 'doublon' => [self::keys([self::PNG, self::PDF, self::PNG]), self::INVALID];
        yield '51 clés' => [self::keys(array_map(fn (int $i) => sprintf('2026/12/%032x.png', $i), range(1, 51))), self::INVALID];
    }

    #[DataProvider('badBodies')]
    #[TestDox('SC-COMMENT-023 — corps invalide → 400 exact, aucun appel au stockage, aucune écriture')]
    public function testBadBodies(string $body, array $expected): void
    {
        $before = $this->fingerprint();
        [$status, $json, $type] = $this->inspect($body);
        self::assertSame([400, $expected], [$status, $json], $this->rawBody());
        self::assertStringContainsString('application/json', $type);
        self::assertSame([], $this->storage->infoCalls);
        self::assertSame($before, $this->fingerprint());
    }

    #[TestDox('SC-COMMENT-023 — corps vide : 400, aucun appel au stockage')]
    public function testEmptyBody(): void
    {
        [$status] = $this->inspect('');
        self::assertSame(400, $status);
        self::assertSame([], $this->storage->infoCalls);
    }

    #[TestDox('SC-COMMENT-023 — bornes permises : 50 clés, clé de 255 caractères, autres champs ignorés → 200')]
    public function testBoundsAccepted(): void
    {
        $keys = array_map(fn (int $i) => sprintf('2026/12/%032x.png', $i), range(1, 50));
        [$status, $json, $type] = $this->inspect(self::keys($keys));
        $this->assertContract200($status, $json, $type);
        self::assertSame($keys, array_keys($json['objects']));
        self::assertSame($keys, $this->storage->infoCalls);

        $long = str_repeat('a', 255);
        [$status, $json, $type] = $this->inspect('{"keys":["' . $long . '"],"autre":[1,2]}');
        $this->assertContract200($status, $json, $type);
        self::assertSame([$long => null], $json['objects']);
    }

    // ------------------------------------------------------------------ clés hors KEY_PATTERN

    /** @return iterable<string, array{0: string}> */
    public static function notUploadKeys(): iterable
    {
        yield 'remontée' => ['../../etc/passwd'];
        yield 'hexadécimal majuscule' => ['2026/12/0123456789ABCDEF0123456789ABCDEF.png'];
        yield 'extension majuscule' => ['2026/12/0123456789abcdef0123456789abcdef.PNG'];
        yield 'nom de 121 caractères' => ['2026/12/0123456789abcdef0123456789abcdef/' . str_repeat('n', 121)];
        yield 'saut de ligne final' => [self::PNG . "\n"];
        yield 'requête' => [self::PNG . '?x=1'];
        yield 'préfixe uploads' => ['uploads/' . self::PNG];
        yield 'chemin absolu' => ['/' . self::PNG];
        yield 'zéro' => ['0'];
        yield 'non ASCII' => ['2026/12/0123456789abcdef0123456789abcdef/été.pdf'];
    }

    #[DataProvider('notUploadKeys')]
    #[TestDox('SC-COMMENT-023 — clé hors Uploads::KEY_PATTERN → null sans appel au stockage, clé JSON identique octet pour octet')]
    public function testNotUploadKeyIsNullWithoutStorageCall(string $key): void
    {
        $this->storage->objects[$key] = ['type' => 'text/plain', 'size' => 1];
        [$status, $json, $type] = $this->inspect(self::keys([$key, self::PNG]));
        $this->assertContract200($status, $json, $type);
        self::assertSame([$key, self::PNG], array_map('strval', array_keys($json['objects'])));
        self::assertNull($json['objects'][$key]);
        self::assertSame(['type' => 'image/png', 'size' => 48213], $json['objects'][self::PNG]);
        self::assertSame([self::PNG], $this->storage->infoCalls);
    }

    #[TestDox('SC-COMMENT-023 — objects toujours un objet JSON : clé numérique seule → {"objects":{"0":null}}, jamais une liste')]
    public function testObjectsIsAlwaysAnObject(): void
    {
        [$status, $json, $type] = $this->inspect(self::keys(['0']));
        $this->assertContract200($status, $json, $type);
        self::assertSame('{"objects":{"0":null}}', $this->rawBody());
        [$status] = $this->inspect(self::keys(['0', '1']));
        self::assertSame(200, $status);
        self::assertSame('{"objects":{"0":null,"1":null}}', $this->rawBody());
    }

    #[TestDox('SC-COMMENT-023 — type et taille du stockage sans troncature (type de 200 caractères, taille au-delà de INT)')]
    public function testNoTruncation(): void
    {
        $long = 'application/' . str_repeat('x', 188);
        $this->storage->objects[self::PDF] = ['type' => $long, 'size' => 3000000000];
        [$status, $json, $type] = $this->inspect(self::keys([self::PDF]));
        $this->assertContract200($status, $json, $type);
        self::assertSame([self::PDF => ['type' => $long, 'size' => 3000000000]], $json['objects']);
    }

    #[TestDox('SC-COMMENT-023 — clé connue à la casse près : interrogée telle quelle, réponse sous la clé demandée')]
    public function testKeyEchoedExactly(): void
    {
        $upper = '2026/12/fedcba9876543210fedcba9876543210/Rapport.pdf';
        [$status, $json, $type] = $this->inspect(self::keys([$upper, self::PDF]));
        $this->assertContract200($status, $json, $type);
        self::assertSame([$upper => null, self::PDF => ['type' => 'application/pdf', 'size' => 1234]], $json['objects']);
        self::assertSame([$upper, self::PDF], $this->storage->infoCalls);
    }

    // ------------------------------------------------------------------ erreur du stockage, effets

    #[TestDox('SC-COMMENT-023 — erreur du stockage (autre qu\'absent) → 500 « Erreur interne du serveur. », jamais un null, aucune trace')]
    public function testStorageErrorIs500(): void
    {
        $this->storage->failOn = self::PDF;
        [$status, $json, $type] = $this->inspect(self::keys([self::PNG, self::PDF]));
        self::assertSame([500, ['error' => 'Erreur interne du serveur.']], [$status, $json]);
        self::assertStringContainsString('application/json', $type);
        $raw = $this->rawBody();
        self::assertStringNotContainsString('SENTINELLE', $raw);
        self::assertStringNotContainsString('t4-secret', $raw);
        self::assertStringNotContainsString('RuntimeException', $raw);
        self::assertStringNotContainsString(self::PNG, $raw);
    }

    #[TestDox('SC-COMMENT-023 — aucun effet : ni écriture dans le stockage ni en base, rejouable à l\'identique')]
    public function testNoSideEffect(): void
    {
        $before = $this->fingerprint();
        $body = self::keys([self::PNG, self::ABSENT, '../x']);
        [$s1, $first] = $this->inspect($body);
        [$s2, $second] = $this->inspect($body);
        self::assertSame([200, 200], [$s1, $s2]);
        self::assertSame($first, $second);
        self::assertSame(0, $this->storage->writes);
        self::assertSame($before, $this->fingerprint());
        self::assertSame([self::PNG, self::ABSENT, self::PNG, self::ABSENT], $this->storage->infoCalls);
    }

    #[TestDox('SC-COMMENT-023 — GET refusé (POST seul) : aucun appel au stockage')]
    public function testOnlyPost(): void
    {
        [$status] = $this->api('GET', '/internal/storage/inspect', null, null, ['X-Internal-Secret' => self::BOARD_SECRET]);
        self::assertContains($status, [404, 405]);
        self::assertSame([], $this->storage->infoCalls);
    }
}
