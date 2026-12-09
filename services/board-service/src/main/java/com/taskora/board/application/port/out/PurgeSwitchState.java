package com.taskora.board.application.port.out;

/** État de l'interrupteur {@code TRASH_PURGE_OWNER} (board-migration.md §5.2). */
public enum PurgeSwitchState {
  /** Purge par Symfony. */
  API,
  /** Purge par board-service. */
  BOARD,
  /** Purge suspendue des deux côtés. */
  NONE,
  /** Fichier absent, illisible ou ligne absente, double ou non conforme : inactif. */
  UNREADABLE
}
