package com.taskora.imports.application.port.out;

import java.io.Serial;

/** Commande non appliquée par board-service : seul son statut HTTP est conservé. */
public class BoardImportException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  private final int status;
  private final boolean maybeApplied;

  /**
   * Crée l'exception.
   *
   * @param status statut reçu, ou 0 si la réponse a été perdue
   */
  public BoardImportException(int status) {
    this(status, status == 0 || status == 502 || status == 504);
  }

  /**
   * Crée l'exception quand un envoi précédent a pu être appliqué.
   *
   * @param status statut reçu, ou 0 si la réponse a été perdue
   * @param maybeApplied vrai si la commande a peut-être été appliquée
   */
  public BoardImportException(int status, boolean maybeApplied) {
    super("board-service : statut " + status);
    this.status = status;
    this.maybeApplied = maybeApplied;
  }

  /**
   * Statut reçu.
   *
   * @return statut, ou 0 si la réponse a été perdue
   */
  public int status() {
    return status;
  }

  /**
   * La réponse d'un envoi a été perdue : la commande a peut-être été appliquée.
   *
   * @return vrai s'il faut vérifier avant de relancer
   */
  public boolean maybeApplied() {
    return maybeApplied;
  }
}
