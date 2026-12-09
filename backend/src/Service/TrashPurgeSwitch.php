<?php

namespace App\Service;

/**
 * Interrupteur de la purge planifiée (T5, B-ADR-17 point 6) : lit le fichier d'amonts de `web`
 * (TRASH_PURGE_SWITCH_FILE, défaut /run/taskora-switches/upstreams.conf) et rend le propriétaire de
 * la purge : 'api', 'board', 'none' ou 'unreadable' (fichier absent, illisible, ligne absente,
 * double ou non conforme à `^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$`).
 * Relu à chaque appel, jamais mis en cache.
 *
 * Squelette (BackTesteur) : le comportement est écrit par BackCodeur.
 */
class TrashPurgeSwitch
{
    public const DEFAULT_FILE = '/run/taskora-switches/upstreams.conf';

    public function __construct(private string $file = self::DEFAULT_FILE) {}

    /** @return 'api'|'board'|'none'|'unreadable' */
    public function owner(): string
    {
        throw new \LogicException('BackCodeur');
    }
}
