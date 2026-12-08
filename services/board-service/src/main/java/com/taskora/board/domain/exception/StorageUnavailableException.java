package com.taskora.board.domain.exception;

import java.io.Serial;

/**
 * U10 / B-ADR-6 : inspection du stockage impossible, ou droit {@code INSERT} sur {@code attachment}
 * absent (1142) → 503 {@code Service de fichiers indisponible, réessayez.}, rien d'écrit.
 */
public class StorageUnavailableException extends BoardDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message exact du contrat ({@code StorageUnavailable}). */
  public static final String MESSAGE = "Service de fichiers indisponible, réessayez.";

  /** Crée l'exception avec le message du contrat. */
  public StorageUnavailableException() {
    super(MESSAGE);
  }
}
