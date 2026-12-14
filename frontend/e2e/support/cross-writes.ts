import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

import { BoardConfig } from './cards';

// État de SC-BOARD-023 transmis d'une configuration à l'autre dans une même pile (§8.4) : comptes
// synthétiques et identifiants seulement, jamais de jeton (contrôle de fuite de la CI).

export interface CrossWritesEntry {
  attachment: null | string;
  boardId: number;
  boardTitle: string;
  cardId: number;
  cardTitle: string;
  config: 'C1' | 'C2' | 'C3' | 'C4' | 'C5';
  email: string;
  /** Plus grand numéro de carte attribué sur ce tableau (égal à son nombre de cartes). */
  lastNumber: number;
  listId: number;
  /** Mot de passe aléatoire du compte de test, nécessaire à la reconnexion en C0. */
  password: string;
}

const STATE_FILE = 'sc-board-023.json';

function statePath(): string {
  const directory = process.env['E2E_BOARD_STATE_DIR'];
  if (!directory) {
    throw new Error(
      'E2E_BOARD_STATE_DIR (dossier conservé de C1 à C0, ordre C1 → C5 → C4 → C3 → C2 → C0) est ' +
        'obligatoire pour SC-BOARD-023.',
    );
  }
  const absolute = resolve(directory);
  if (/\/reports(\/|$)/.test(absolute)) {
    throw new Error('E2E_BOARD_STATE_DIR doit être hors de reports/ (artefacts publiés).');
  }
  return join(absolute, STATE_FILE);
}

export function readEntries(): CrossWritesEntry[] {
  const path = statePath();
  if (!existsSync(path)) return [];
  return (JSON.parse(readFileSync(path, 'utf8')) as { entries: CrossWritesEntry[] }).entries;
}

function write(entries: CrossWritesEntry[]) {
  const path = statePath();
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, JSON.stringify({ entries }, null, 2), { mode: 0o600 });
}

/**
 * Début d'une écriture : retire l'état périmé, pour que C0 ne relise jamais celui d'une
 * exécution antérieure après un échec. C1 ouvre le cycle (tout est effacé) ; C5, C4, C3 et
 * C2 effacent seulement le leur.
 */
export function discardEntries(config: 'C1' | 'C2' | 'C3' | 'C4' | 'C5') {
  write(config === 'C1' ? [] : readEntries().filter((e) => e.config !== config));
}

export function appendEntry(entry: CrossWritesEntry) {
  write([...readEntries(), entry]);
}

/** Dernière entrée écrite en C1, C5, C4, C3 et C2 ; échec explicite si l'une des cinq manque. */
export function latestEntries(current: BoardConfig): CrossWritesEntry[] {
  const entries = readEntries();
  return (['C1', 'C5', 'C4', 'C3', 'C2'] as const).map((config) => {
    const entry = entries.filter((e) => e.config === config).at(-1);
    if (!entry) {
      throw new Error(
        `SC-BOARD-023 [${current}] : état de ${config} absent de E2E_BOARD_STATE_DIR. ` +
          'Jouer C1, C5, C4, C3 puis C2 avant C0, dans la même pile.',
      );
    }
    return entry;
  });
}

export function updateEntry(updated: CrossWritesEntry) {
  write(readEntries().map((e) => (e.cardId === updated.cardId ? updated : e)));
}
