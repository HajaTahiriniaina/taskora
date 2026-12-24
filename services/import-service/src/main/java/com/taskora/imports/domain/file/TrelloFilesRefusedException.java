package com.taskora.imports.domain.file;

import java.io.Serial;

/** Accès refusé aux fichiers Trello d'un tableau : 404 ou 403. */
public final class TrelloFilesRefusedException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  private final int status;

  private TrelloFilesRefusedException(int status, String message) {
    super(message);
    this.status = status;
  }

  /**
   * Tableau absent, à la corbeille ou dont l'appelant n'est pas membre.
   *
   * @return 404
   */
  public static TrelloFilesRefusedException notFound() {
    return new TrelloFilesRefusedException(404, "Tableau introuvable.");
  }

  /**
   * Membre sans droit de gestion.
   *
   * @return 403
   */
  public static TrelloFilesRefusedException notManager() {
    return new TrelloFilesRefusedException(
        403, "Seuls les administrateurs du tableau peuvent transférer les pièces jointes Trello.");
  }

  /**
   * Statut HTTP.
   *
   * @return 404 ou 403
   */
  public int status() {
    return status;
  }
}
