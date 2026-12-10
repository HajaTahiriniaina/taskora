<?php

namespace App\Tests\Support;

use App\Storage\FileStorage;
use Symfony\Component\HttpFoundation\Response;

/**
 * Stockage factice de la libération (SC-TRASH-017, T5) : enregistre chaque lot reçu par
 * deleteMany() ; échoue à la demande sur le lot n° N (1 pour le premier) ; appelle un crochet avant
 * chaque lot (pour observer la base ou simuler une livraison concurrente). Toute autre opération est
 * comptée comme « autre appel » : la libération ne doit passer que par deleteMany. Aucune E/S.
 */
final class ReleasableFileStorage implements FileStorage
{
    /** Message reconnaissable : il ne doit jamais apparaître dans une réponse ni un journal. */
    public const FAILURE_MESSAGE = 'ECHEC-LIBERATION-SENTINELLE t5-secret-cle 2026/12/ffffffffffffffffffffffffffffffff.png';

    /** @var list<list<string>> */
    public array $batches = [];
    /** Numéro (à partir de 1) du lot dont la suppression échoue ; null : aucun. */
    public ?int $failOnBatch = null;
    /** @var (callable(int, list<string>): void)|null appelé avant chaque lot, avec son numéro et ses clés */
    public $beforeBatch = null;
    public int $otherCalls = 0;

    public function deleteMany(array $keys): void
    {
        $n = count($this->batches) + 1;
        if (null !== $this->beforeBatch) {
            ($this->beforeBatch)($n, array_values($keys));
        }
        $this->batches[] = array_values($keys);
        if ($n === $this->failOnBatch) {
            throw new \RuntimeException(self::FAILURE_MESSAGE);
        }
    }

    /** @return list<string> toutes les clés reçues, dans l'ordre */
    public function deleted(): array
    {
        return array_merge([], ...$this->batches);
    }

    /** @return list<int> taille de chaque lot */
    public function batchSizes(): array
    {
        return array_map('count', $this->batches);
    }

    public function put(string $key, string $localPath, string $mimeType): void { ++$this->otherCalls; }
    public function exists(string $key): bool { ++$this->otherCalls; return true; }
    public function info(string $key): ?array { ++$this->otherCalls; return null; }
    public function delete(string $key): void { ++$this->otherCalls; }
    public function download(string $key, string $localPath): void { ++$this->otherCalls; }
    public function readStream(string $key) { ++$this->otherCalls; return fopen('php://memory', 'rb'); }
    public function respond(string $key, string $filename, bool $inline, string $contentType): Response { ++$this->otherCalls; return new Response(); }
    public function describe(): string { return 'releasable (tests)'; }
}
