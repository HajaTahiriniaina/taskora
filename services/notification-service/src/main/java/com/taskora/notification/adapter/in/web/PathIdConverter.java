package com.taskora.notification.adapter.in.web;

import com.taskora.notification.domain.exception.ResourceNotFoundException;
import java.util.regex.Pattern;

/**
 * Identifiant de chemin (EN4, N-DV-10) : forme {@code [1-9][0-9]{0,9}} et au plus 2 147 483 647 ;
 * sinon 404 {@code Ressource introuvable.}, après l'authentification et sans aucune requête SQL.
 */
public final class PathIdConverter {
  /** Entier décimal ASCII sans signe ni zéro initial, au plus 10 chiffres. */
  private static final Pattern DIGITS = Pattern.compile("[1-9][0-9]{0,9}");

  private PathIdConverter() {}

  /**
   * Convertit un segment de chemin.
   *
   * @param segment segment brut ({@code abc}, {@code 0}, {@code -1}, {@code 06}, {@code
   *     99999999999} refusés)
   * @return identifiant
   * @throws ResourceNotFoundException segment refusé
   */
  public static int parse(String segment) {
    if (!DIGITS.matcher(segment).matches() || Long.parseLong(segment) > Integer.MAX_VALUE) {
      throw new ResourceNotFoundException();
    }
    return Integer.parseInt(segment);
  }
}
