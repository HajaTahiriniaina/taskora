package com.taskora.board.domain.exception;

import java.io.Serial;

/** Trop de copies de tableaux à la fois → 503, à réessayer ; rien n'a été chargé. */
public class BoardCopyBusyException extends BoardDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message exact du contrat. */
  public static final String MESSAGE = "Trop de copies en cours, réessayez.";

  /** Crée l'exception avec le message du contrat. */
  public BoardCopyBusyException() {
    super(MESSAGE);
  }
}
