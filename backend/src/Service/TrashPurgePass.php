<?php

namespace App\Service;

use Doctrine\DBAL\Connection;
use Psr\Log\LoggerInterface;

/**
 * Une passe de la purge planifiée côté Symfony (T5, B-ADR-17 point 8) : autorisation locale
 * (TRASH_PURGE_ENABLED ≠ off), interrupteur = api, verrou nommé GET_LOCK('taskora.trash-purge', 0)
 * sur la connexion DBAL, relecture de l'interrupteur, Trash::purgeExpired, RELEASE_LOCK dans un
 * finally.
 *
 * Squelette (BackTesteur) : le comportement est écrit par BackCodeur.
 */
class TrashPurgePass
{
    public function __construct(
        private TrashPurgeSwitch $switch,
        private Trash $trash,
        private Connection $connection,
        private LoggerInterface $logger,
    ) {}

    /**
     * @return array{outcome: string, reason?: string, owner: string, boards?: int, lists?: int, cards?: int, durationMs?: int, error?: string}
     */
    public function run(): array
    {
        throw new \LogicException('BackCodeur');
    }

    /** @return array{enabled: bool, owner: string, active: bool} */
    public function status(): array
    {
        throw new \LogicException('BackCodeur');
    }
}
