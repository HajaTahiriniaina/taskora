<?php

namespace App\Command;

use App\Service\TrashPurgePass;
use Symfony\Component\Console\Attribute\AsCommand;
use Symfony\Component\Console\Attribute\Option;
use Symfony\Component\Console\Style\SymfonyStyle;

/**
 * Une passe de la purge planifiée, avec une ligne de journal « exécutée » ou « sautée » (T5,
 * B-ADR-17 point 8) ; --status : état effectif sans rien purger.
 *
 * Squelette (BackTesteur) : le comportement est écrit par BackCodeur.
 */
#[AsCommand('app:trash:purge-pass', 'Joue une passe de purge de la corbeille (interrupteur et verrou compris)')]
class TrashPurgePassCommand
{
    public function __construct(private TrashPurgePass $pass) {}

    public function __invoke(SymfonyStyle $io, #[Option('Affiche l\'état effectif de la purge sans rien purger')] bool $status = false): int
    {
        throw new \LogicException('BackCodeur');
    }
}
