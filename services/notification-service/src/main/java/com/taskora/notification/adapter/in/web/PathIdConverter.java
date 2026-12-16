package com.taskora.notification.adapter.in.web;

/**
 * Identifiant de chemin (EN4, N-DV-10) : forme {@code [1-9][0-9]{0,9}} et au plus 2 147 483 647 ;
 * sinon 404 {@code Ressource introuvable.}, après l'authentification et sans aucune requête SQL.
 * Squelette de T1 (BackTesteur).
 */
public final class PathIdConverter {
  private PathIdConverter() {}

  /**
   * Convertit un segment de chemin.
   *
   * @param segment segment brut ({@code abc}, {@code 0}, {@code -1}, {@code 06}, {@code
   *     99999999999} refusés)
   * @return identifiant
   * @throws com.taskora.notification.domain.exception.ResourceNotFoundException segment refusé
   */
  public static int parse(String segment) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
