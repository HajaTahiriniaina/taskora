<?php

namespace App\Command;

use App\Service\TrashPurgePass;
use Psr\Log\LoggerInterface;
use Symfony\Component\Console\Attribute\AsCommand;
use Symfony\Component\Console\Attribute\Option;
use Symfony\Component\Console\Style\SymfonyStyle;

/**
 * Une passe de la purge planifiée, avec une ligne de journal « exécutée », « sautée » ou « en échec »
 * (T5, B-ADR-17 point 8) ; --status : état effectif sans rien purger. Les lignes ne contiennent que
 * des nombres et des jetons : jamais de clé, de nom ni de titre.
 */
#[AsCommand('app:trash:purge-pass', 'Joue une passe de purge de la corbeille (interrupteur et verrou compris)')]
class TrashPurgePassCommand
{
    public function __construct(private TrashPurgePass $pass, private LoggerInterface $logger) {}

    public function __invoke(SymfonyStyle $io, #[Option('Affiche l\'état effectif de la purge sans rien purger')] bool $status = false): int
    {
        if ($status) {
            $state = $this->pass->status();
            $this->emit($io, sprintf(
                'trash-purge switch side=api enabled=%s owner=%s active=%s',
                $state['enabled'] ? 'on' : 'off',
                $state['owner'],
                $state['active'] ? 'yes' : 'no',
            ));

            return 0;
        }

        $r = $this->pass->run();
        $line = match ($r['outcome']) {
            'executed' => sprintf('trash-purge pass side=api outcome=executed boards=%d lists=%d cards=%d durationMs=%d', $r['boards'] ?? 0, $r['lists'] ?? 0, $r['cards'] ?? 0, $r['durationMs'] ?? 0),
            'skipped' => sprintf('trash-purge pass side=api outcome=skipped reason=%s owner=%s', $r['reason'] ?? 'unknown', $r['owner']),
            default => sprintf('trash-purge pass side=api outcome=failed error=%s', $r['error'] ?? 'Error'),
        };
        $this->emit($io, $line);

        return 0;
    }

    private function emit(SymfonyStyle $io, string $line): void
    {
        $this->logger->info($line);
        $io->writeln($line);
    }
}
