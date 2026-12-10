<?php

namespace App\Service;

/**
 * Interrupteur de la purge planifiée (T5, B-ADR-17 point 6) : lit le fichier d'amonts de `web`
 * (TRASH_PURGE_SWITCH_FILE, défaut /run/taskora-switches/upstreams.conf) et rend le propriétaire de
 * la purge : 'api', 'board', 'none' ou 'unreadable' (fichier absent, illisible, ligne absente,
 * double ou non conforme à `^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$`).
 * Relu à chaque appel, jamais mis en cache : inactif par défaut (une purge en retard est sans effet,
 * deux purges simultanées sont exclues).
 */
class TrashPurgeSwitch
{
    public const DEFAULT_FILE = '/run/taskora-switches/upstreams.conf';
    private const LINE = '/^map "" \$trash_purge_owner \{ default "(api|board|none)"; \}$/D';

    public function __construct(private string $file = self::DEFAULT_FILE) {}

    /** @return 'api'|'board'|'none'|'unreadable' */
    public function owner(): string
    {
        if ('' === $this->file || !is_file($this->file)) {
            return 'unreadable';
        }
        $content = @file_get_contents($this->file);
        if (false === $content) {
            return 'unreadable';
        }
        $mentions = [];
        foreach (explode("\n", $content) as $line) {
            if (str_contains($line, 'trash_purge_owner')) {
                $mentions[] = $line;
            }
        }
        if (1 !== count($mentions) || 1 !== preg_match(self::LINE, $mentions[0], $m)) {
            return 'unreadable';
        }

        return $m[1];
    }
}
