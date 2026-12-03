package com.taskora.board.application.port.in;

/**
 * Paramètres d'une page d'historique, lus comme {@code getInt} de Symfony.
 *
 * @param limit {@code limit} demandé (30 par défaut) ; borné à 1..100 par le cas d'utilisation
 * @param before {@code before} demandé (0 par défaut) : identifiant d'une entrée de la même carte
 *     après laquelle reprendre ; 0, négatif, inexistant ou d'une autre carte → première page
 */
public record ActivityPageRequest(long limit, long before) {

  /** Taille de page par défaut. */
  public static final long DEFAULT_LIMIT = 30;

  /** Taille de page maximale. */
  public static final long MAX_LIMIT = 100;

  /**
   * Taille de page effective : {@code max(1, min(100, limit))}.
   *
   * @return taille entre 1 et 100
   */
  public int effectiveLimit() {
    return (int) Math.max(1, Math.min(MAX_LIMIT, limit));
  }
}
