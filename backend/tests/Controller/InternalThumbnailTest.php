<?php

namespace App\Tests\Controller;

use App\Entity\Attachment;
use App\Entity\BoardList;
use App\Entity\Card;
use App\Entity\User;
use App\Service\Uploads;
use App\Storage\FileStorage;
use App\Tests\Support\ApiTestCase;
use App\Tests\Support\RecordingFileStorage;
use PHPUnit\Framework\Attributes\DataProvider;
use PHPUnit\Framework\Attributes\TestDox;

/**
 * SC-CARD-037 (T2, U12) — POST /internal/attachments/{id}/thumbnail : contrat symfony.internal.yaml
 * (ensureThumbnail). Secret INTERNAL_SECRET_BOARD_TO_SYMFONY seul ; reprend Uploads::thumbnailFor :
 * image sans miniature → thumb_key créé et enregistré ; miniature existante → même clé sans nouvelle
 * génération ; non image → thumbKey null ; inexistante → 404 ; échec du stockage → 200 thumbKey null,
 * sans trace. Stockage factice (RecordingFileStorage), aucun réseau, secrets factices.
 */
final class InternalThumbnailTest extends ApiTestCase
{
    private const DENIED = ['error' => 'Accès interne refusé.'];
    private const THUMB_KEY = '#^\d{4}/\d{2}/[a-f0-9]{32}/thumb\.webp$#';

    private RecordingFileStorage $storage;
    private User $alice;
    private Attachment $image;
    private Attachment $pdf;

    protected function setUp(): void
    {
        parent::setUp();
        $this->fixture();
    }

    /** Données et stockage factice ; à rappeler après chaque boot() (le schéma est recréé). */
    private function fixture(): void
    {
        $this->storage = new RecordingFileStorage();
        static::getContainer()->set(FileStorage::class, $this->storage);
        $this->alice = $this->user('alice@exemple.test', 'Alice Martin');
        $board = $this->board($this->alice, 'Lancement produit');
        $list = new BoardList($board, 'À faire', 0);
        $card = new Card($list, 'Carte', 0, $this->alice, 1);
        $this->image = new Attachment($card, $this->alice, 'photo.png', '2026/12/'.str_repeat('a1', 16).'/photo.png', 'image/png', 4096);
        $this->pdf = new Attachment($card, $this->alice, 'notes.pdf', '2026/12/'.str_repeat('b2', 16).'/notes.pdf', 'application/pdf', 4096);
        foreach ([$list, $card, $this->image, $this->pdf] as $e) {
            $this->em->persist($e);
        }
        $this->em->flush();
    }

    /** @return array{0: int, 1: mixed, 2: string} */
    private function thumb(int|string $id, ?string $secret = self::BOARD_SECRET): array
    {
        $headers = null === $secret ? [] : ['X-Internal-Secret' => $secret];

        return $this->api('POST', '/internal/attachments/'.$id.'/thumbnail', null, null, $headers);
    }

    private function storedKey(int $id): ?string
    {
        $v = $this->em->getConnection()->fetchOne('SELECT thumb_key FROM attachment WHERE id = ?', [$id]);

        return false === $v ? null : $v;
    }

    /** Schéma 200 du contrat : objet {thumbKey: string|null}, rien d'autre, JSON. */
    private function assertContract200(int $status, mixed $json, string $type): void
    {
        self::assertSame(200, $status);
        self::assertStringContainsString('application/json', $type);
        self::assertIsArray($json);
        self::assertSame(['thumbKey'], array_keys($json));
        self::assertTrue(null === $json['thumbKey'] || is_string($json['thumbKey']));
    }

    #[TestDox('SC-CARD-037 — contrôle du montage : le stockage factice est bien celui d\'Uploads')]
    public function testDoubleIsWired(): void
    {
        $key = static::getContainer()->get(Uploads::class)->thumbnailFor($this->image);
        self::assertMatchesRegularExpression(self::THUMB_KEY, (string) $key);
        self::assertSame(1, $this->storage->downloads);
        self::assertSame([$key], $this->storage->puts);
    }

    // ------------------------------------------------------------------ U12 : secrets

    #[TestDox('SC-CARD-037 — secret de board-service : 200, miniature créée et enregistrée (attachment.thumb_key)')]
    public function testBoardSecretCreatesThumbnail(): void
    {
        [$status, $json, $type] = $this->thumb($this->image->getId());
        $this->assertContract200($status, $json, $type);
        self::assertMatchesRegularExpression(self::THUMB_KEY, (string) $json['thumbKey']);
        self::assertSame($json['thumbKey'], $this->storedKey($this->image->getId()));
        self::assertSame([$json['thumbKey']], $this->storage->puts);
    }

    /** @return iterable<string, array{0: ?string}> */
    public static function wrongSecrets(): iterable
    {
        yield 'secret d\'identity' => [self::IDENTITY_SECRET];
        yield 'secret aléatoire' => ['aleatoire-0123456789abcdef0123456789abcdef'];
        yield 'secret vide' => [''];
        yield 'secret absent' => [null];
    }

    #[DataProvider('wrongSecrets')]
    #[TestDox('SC-CARD-037 — U12 : mauvais secret → 401 « Accès interne refusé. », aucune génération')]
    public function testWrongSecretDenied(?string $secret): void
    {
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), $secret), 0, 2));
        self::assertSame(0, $this->storage->downloads);
        self::assertNull($this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — U12 : INTERNAL_SECRET_IDENTITY_TO_BOARD (secret d\'identity) → 401')]
    public function testIdentityClaimSecretDenied(): void
    {
        $claim = 'test-identity-claim-0123456789abcdef01';
        $this->setSecrets(self::IDENTITY_SECRET, self::BOARD_SECRET, $claim);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), $claim), 0, 2));
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), self::IDENTITY_SECRET), 0, 2));
        self::assertSame(200, $this->thumb($this->image->getId())[0]);
    }

    #[TestDox('SC-CARD-037 — U12 : INTERNAL_API_SECRET égal à INTERNAL_SECRET_BOARD_TO_SYMFONY → 401 même avec le bon secret')]
    public function testEqualSecretsDenied(): void
    {
        $this->setSecrets(self::BOARD_SECRET, self::BOARD_SECRET);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), self::BOARD_SECRET), 0, 2));
        self::assertSame(0, $this->storage->downloads);
        self::assertNull($this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — U12 : secret serveur vide → 401, y compris avec un en-tête vide ou absent')]
    public function testEmptyServerSecretDenied(): void
    {
        $this->setSecrets(self::IDENTITY_SECRET, '');
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), ''), 0, 2));
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), null), 0, 2));
        self::assertSame(0, $this->storage->downloads);
    }

    #[TestDox('SC-CARD-037 — U12 : secret serveur absent de l\'environnement → 401')]
    public function testUnsetServerSecretDenied(): void
    {
        $this->setSecrets(self::IDENTITY_SECRET, null);
        $this->boot();
        $this->fixture();
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), ''), 0, 2));
        self::assertSame([401, self::DENIED], array_slice($this->thumb($this->image->getId(), self::BOARD_SECRET), 0, 2));
    }

    #[TestDox('SC-CARD-037 — un JWT valide seul ne donne jamais accès à la route interne')]
    public function testJwtAloneDenied(): void
    {
        $path = '/internal/attachments/'.$this->image->getId().'/thumbnail';
        [$status, $json] = $this->api('POST', $path, $this->alice);
        self::assertSame([401, self::DENIED], [$status, $json]);
        self::assertSame(0, $this->storage->downloads);
        // Le JWT n'aide pas non plus avec un mauvais secret.
        [$status] = $this->api('POST', $path, $this->alice, null, ['X-Internal-Secret' => self::IDENTITY_SECRET]);
        self::assertSame(401, $status);
    }

    #[TestDox('SC-CARD-037 — le secret est vérifié avant l\'existence : pièce jointe inexistante sans bon secret → 401, pas 404')]
    public function testSecretCheckedBeforeLookup(): void
    {
        self::assertSame([401, self::DENIED], array_slice($this->thumb(999999, null), 0, 2));
        self::assertSame([401, self::DENIED], array_slice($this->thumb(999999, self::IDENTITY_SECRET), 0, 2));
    }

    // ------------------------------------------------------------------ comportement

    #[TestDox('SC-CARD-037 — miniature existante : même clé, aucune nouvelle génération (ni téléchargement ni écriture)')]
    public function testExistingThumbnailReused(): void
    {
        $existing = '2026/12/'.str_repeat('c3', 16).'/thumb.webp';
        $this->image->setThumbKey($existing);
        $this->em->flush();
        [$status, $json, $type] = $this->thumb($this->image->getId());
        $this->assertContract200($status, $json, $type);
        self::assertSame($existing, $json['thumbKey']);
        self::assertSame(0, $this->storage->downloads);
        self::assertSame([], $this->storage->puts);
        self::assertSame($existing, $this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — idempotent : deux appels successifs, même clé, une seule génération')]
    public function testIdempotent(): void
    {
        [, $first] = $this->thumb($this->image->getId());
        [$status, $second, $type] = $this->thumb($this->image->getId());
        $this->assertContract200($status, $second, $type);
        self::assertNotNull($first['thumbKey']);
        self::assertSame($first['thumbKey'], $second['thumbKey']);
        self::assertCount(1, $this->storage->puts);
        self::assertSame(1, $this->storage->downloads);
        self::assertSame($first['thumbKey'], $this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — pièce jointe non image : 200 {"thumbKey": null}, rien lu ni écrit')]
    public function testNonImageReturnsNull(): void
    {
        [$status, $json, $type] = $this->thumb($this->pdf->getId());
        $this->assertContract200($status, $json, $type);
        self::assertSame(['thumbKey' => null], $json);
        self::assertSame(0, $this->storage->downloads);
        self::assertSame([], $this->storage->puts);
        self::assertNull($this->storedKey($this->pdf->getId()));
    }

    #[TestDox('SC-CARD-037 — pièce jointe inexistante : 404 « Ressource introuvable. »')]
    public function testUnknownAttachment(): void
    {
        [$status, $json, $type] = $this->thumb(999999);
        self::assertSame(404, $status);
        self::assertStringContainsString('application/json', $type);
        self::assertSame(['error' => 'Ressource introuvable.'], $json);
    }

    /** @return iterable<string, array{0: string}> */
    public static function invalidIds(): iterable
    {
        yield 'texte' => ['abc'];
        yield 'zéro (minimum 1)' => ['0'];
        yield 'négatif' => ['-1'];
        yield 'décimal' => ['1.5'];
        yield 'injection SQL' => ['1%20OR%201=1'];
    }

    #[DataProvider('invalidIds')]
    #[TestDox('SC-CARD-037 — identifiant hors contrat (entier ≥ 1) avec le bon secret : 404, rien généré')]
    public function testInvalidIdIsNotFound(string $id): void
    {
        [$status] = $this->thumb($id);
        self::assertSame(404, $status);
        self::assertSame(0, $this->storage->downloads);
        self::assertNull($this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — échec du téléchargement : 200 {"thumbKey": null}, aucune trace dans le corps, rien enregistré')]
    public function testStorageDownloadFailure(): void
    {
        $this->storage->failDownload = true;
        [$status, $json, $type] = $this->thumb($this->image->getId());
        $this->assertContract200($status, $json, $type);
        self::assertSame(['thumbKey' => null], $json);
        $raw = (string) $this->client->getResponse()->getContent();
        self::assertStringNotContainsString(RecordingFileStorage::FAILURE_MESSAGE, $raw);
        self::assertStringNotContainsString('trace', strtolower($raw));
        self::assertStringNotContainsString('RuntimeException', $raw);
        self::assertNull($this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — échec de l\'écriture de la miniature : 200 {"thumbKey": null}, aucune trace, rien enregistré')]
    public function testStoragePutFailure(): void
    {
        $this->storage->failPut = true;
        [$status, $json, $type] = $this->thumb($this->image->getId());
        $this->assertContract200($status, $json, $type);
        self::assertSame(['thumbKey' => null], $json);
        $raw = (string) $this->client->getResponse()->getContent();
        self::assertStringNotContainsString(RecordingFileStorage::FAILURE_MESSAGE, $raw);
        self::assertStringNotContainsString('RuntimeException', $raw);
        self::assertNull($this->storedKey($this->image->getId()));
    }

    #[TestDox('SC-CARD-037 — après un échec, un appel suivant réussi enregistre la miniature (rejouable)')]
    public function testRetryAfterFailure(): void
    {
        $this->storage->failDownload = true;
        self::assertSame(['thumbKey' => null], $this->thumb($this->image->getId())[1]);
        $this->storage->failDownload = false;
        [$status, $json, $type] = $this->thumb($this->image->getId());
        $this->assertContract200($status, $json, $type);
        self::assertMatchesRegularExpression(self::THUMB_KEY, (string) $json['thumbKey']);
        self::assertSame($json['thumbKey'], $this->storedKey($this->image->getId()));
    }
}
