<?php

namespace App\Command;

use App\Service\Trash;
use App\Service\TrashPurgePass;
use Symfony\Component\Console\Attribute\AsCommand;
use Symfony\Component\Console\Attribute\Option;
use Symfony\Component\Console\Style\SymfonyStyle;

/**
 * Deletes for good the boards, lists and cards in the trash for more than 30 days. Manual command:
 * since T5 it takes the same named lock as the scheduled passes (taskora.trash-purge, shared with
 * board-service) and refuses, exit code 1, when another purge holds it.
 */
#[AsCommand('app:trash:purge', 'Vide la corbeille des éléments supprimés depuis plus de 30 jours (fichiers S3 compris)')]
class TrashPurgeCommand
{
    public function __construct(private Trash $trash, private TrashPurgePass $pass) {}

    public function __invoke(SymfonyStyle $io, #[Option('Ancienneté minimale en jours')] int $days = Trash::RETENTION_DAYS): int
    {
        if (!$this->pass->acquireLock()) {
            $io->error('Une purge de la corbeille est déjà en cours (verrou taskora.trash-purge tenu) : rien n\'est purgé.');

            return 1;
        }
        try {
            $r = $this->trash->purgeExpired(max(0, $days));
        } finally {
            $this->pass->releaseLock();
        }
        $io->success(sprintf('Corbeille purgée : %d tableau(x), %d liste(s), %d carte(s) supprimés définitivement.', $r['boards'], $r['lists'], $r['cards']));
        return 0;
    }
}
