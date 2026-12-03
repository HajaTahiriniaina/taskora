<?php

namespace App\Tests\Support;

use App\Storage\FileStorage;
use Symfony\Component\HttpFoundation\Response;

/**
 * Stockage factice des tests : compte les appels, sert une image PNG assez grande pour qu'une
 * miniature soit générée (Uploads::thumbnail ignore les petites images), ou échoue à la demande.
 * Aucune E/S réseau ni disque hors du fichier temporaire fourni par l'appelant.
 */
final class RecordingFileStorage implements FileStorage
{
    /** Message volontairement reconnaissable : il ne doit jamais apparaître dans une réponse. */
    public const FAILURE_MESSAGE = 'ECHEC-STOCKAGE-TRACE-SENTINELLE';

    public int $downloads = 0;
    /** @var list<string> */
    public array $puts = [];
    public bool $failDownload = false;
    public bool $failPut = false;

    public function put(string $key, string $localPath, string $mimeType): void
    {
        if ($this->failPut) {
            throw new \RuntimeException(self::FAILURE_MESSAGE);
        }
        $this->puts[] = $key;
    }

    public function download(string $key, string $localPath): void
    {
        ++$this->downloads;
        if ($this->failDownload) {
            throw new \RuntimeException(self::FAILURE_MESSAGE);
        }
        $img = imagecreatetruecolor(1400, 1000);
        imagepng($img, $localPath);
    }

    public function exists(string $key): bool { return true; }
    public function info(string $key): ?array { return ['size' => 1, 'type' => 'image/png']; }
    public function delete(string $key): void {}
    public function deleteMany(array $keys): void {}
    public function readStream(string $key) { return fopen('php://memory', 'rb'); }
    public function respond(string $key, string $filename, bool $inline, string $contentType): Response { return new Response(); }
    public function describe(): string { return 'recording (tests)'; }
}
