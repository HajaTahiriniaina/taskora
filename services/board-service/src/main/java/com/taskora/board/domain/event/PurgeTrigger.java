package com.taskora.board.domain.event;

/** Déclencheur d'une purge (board-service.internal.yaml, {@code PurgeTrigger}). */
public enum PurgeTrigger {
  /** Route {@code DELETE /api/trash/…} : acteur = appelant. */
  USER,
  /** Purge planifiée : acteur {@code null}. */
  SCHEDULE
}
