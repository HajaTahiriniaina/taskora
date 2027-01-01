package com.taskora.board.domain.exception;

import java.io.Serial;

/** Tableau au-delà de la taille permise pour une copie → 422 ; réessayer ne sert à rien. */
public class BoardTooLargeToCopyException extends BoardDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message exact du contrat. */
  public static final String MESSAGE = "Ce tableau est trop volumineux pour être copié.";

  /** Crée l'exception avec le message du contrat. */
  public BoardTooLargeToCopyException() {
    super(MESSAGE);
  }
}
