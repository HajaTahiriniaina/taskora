package com.taskora.imports.application.port.out;

import java.io.Serial;

/** Commande non appliquée par board-service : seul son statut HTTP est conservé. */
public class BoardImportException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  private final int status;

  /**
   * Crée l'exception.
   *
   * @param status statut reçu, ou 0 si la réponse a été perdue
   */
  public BoardImportException(int status) {
    super("board-service : statut " + status);
    this.status = status;
  }

  /**
   * Statut reçu.
   *
   * @return statut, ou 0 si la réponse a été perdue
   */
  public int status() {
    return status;
  }
}
