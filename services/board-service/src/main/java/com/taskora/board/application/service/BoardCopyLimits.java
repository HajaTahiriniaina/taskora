package com.taskora.board.application.service;

import java.time.Duration;

/**
 * Bornes des copies de tableaux (B-ADR-19).
 *
 * @param places copies en mémoire à la fois
 * @param waiting demandes en attente d'une place, au plus
 * @param maxWait attente d'une place, au plus
 * @param maxBytes taille d'une copie, au plus (voir {@code BoardCopyReadPort#weight})
 */
public record BoardCopyLimits(int places, int waiting, Duration maxWait, long maxBytes) {
  /** Refuse des bornes qui bloqueraient toute copie. */
  public BoardCopyLimits {
    if (places < 1 || waiting < 0 || maxWait.isNegative() || maxBytes < 1) {
      throw new IllegalArgumentException("Bornes de copie invalides.");
    }
  }
}
