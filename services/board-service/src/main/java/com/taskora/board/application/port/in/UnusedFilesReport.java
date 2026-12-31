package com.taskora.board.application.port.in;

/**
 * Résultat de la recherche des fichiers orphelins : des nombres, jamais une clé.
 *
 * @param total fichiers de la liste
 * @param used fichiers encore utilisés, gardés
 * @param unused fichiers qui ne servent nulle part
 * @param confirmationRequired vrai si plus de la moitié des fichiers semblent inutilisés (donc
 *     aussi quand la base n'en connaît aucun)
 * @param outcome suite donnée
 * @param messages messages {@code StorageKeysReleased} écrits
 */
public record UnusedFilesReport(
    int total, int used, int unused, boolean confirmationRequired, Outcome outcome, int messages) {

  /** Suite donnée à la demande. */
  public enum Outcome {
    /** Comptage seul. */
    COUNTED,
    /** Fichiers inutilisés envoyés à la suppression (aucun s'il n'y en a pas). */
    RELEASED,
    /** Refus : confirmation exigée et absente. */
    CONFIRMATION_REQUIRED,
    /** Refus : le nombre confirmé n'est pas le nombre de fichiers à supprimer. */
    CONFIRMATION_MISMATCH
  }
}
