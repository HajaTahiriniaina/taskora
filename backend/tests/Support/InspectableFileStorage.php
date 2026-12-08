<?php

namespace App\Tests\Support;

use App\Storage\FileStorage;
use Symfony\Component\HttpFoundation\Response;

/**
 * Stockage factice de l'inspection (SC-COMMENT-023) : table clé → {type, size} ; enregistre chaque
 * appel à info() ; échoue à la demande (comme S3FileStorage::info qui relance toute exception S3
 * autre que 404). Toute écriture ou suppression est comptée : l'inspection ne doit en faire aucune.
 * Aucune E/S réseau ni disque.
 */
final class InspectableFileStorage implements FileStorage
{
    /** Message reconnaissable : il ne doit jamais apparaître dans une réponse. */
    public const FAILURE_MESSAGE = 'ECHEC-INSPECTION-TRACE-SENTINELLE t4-secret-cle';

    /** @var array<string, array{type: string, size: int}> */
    public array $objects = [];
    /** @var list<string> */
    public array $infoCalls = [];
    /** Clé dont l'inspection échoue (null : aucune). */
    public ?string $failOn = null;
    public int $writes = 0;

    public function info(string $key): ?array
    {
        $this->infoCalls[] = $key;
        if ($key === $this->failOn) {
            throw new \RuntimeException(self::FAILURE_MESSAGE);
        }
        $o = $this->objects[$key] ?? null;

        return null === $o ? null : ['size' => $o['size'], 'type' => $o['type']];
    }

    public function put(string $key, string $localPath, string $mimeType): void { ++$this->writes; }
    public function exists(string $key): bool { return isset($this->objects[$key]); }
    public function delete(string $key): void { ++$this->writes; }
    public function deleteMany(array $keys): void { ++$this->writes; }
    public function download(string $key, string $localPath): void { ++$this->writes; }
    public function readStream(string $key) { return fopen('php://memory', 'rb'); }
    public function respond(string $key, string $filename, bool $inline, string $contentType): Response { return new Response(); }
    public function describe(): string { return 'inspectable (tests)'; }
}
