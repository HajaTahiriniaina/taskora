package com.taskora.security.jwt;

import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * AuthorizationHeaderTokenExtractor de Lexik : l'en-tête doit se découper en exactement deux
 * morceaux sur l'espace, le premier valant « Bearer » (casse ignorée), le second non vide. Sinon :
 * aucun jeton.
 */
public final class LexikTokenExtractor {
  private static final String PREFIX = "Bearer";

  /**
   * Extrait le jeton de l'en-tête {@code Authorization}.
   *
   * @param authorizationHeader valeur de l'en-tête, ou null s'il est absent
   * @return le jeton, ou vide s'il est absent ou mal formé
   */
  public Optional<String> extract(@Nullable String authorizationHeader) {
    if (authorizationHeader == null || authorizationHeader.isEmpty()) {
      return Optional.empty();
    }
    String[] parts = authorizationHeader.split(" ", -1);
    if (parts.length != 2 || !PREFIX.equalsIgnoreCase(parts[0]) || parts[1].isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(parts[1]);
  }
}
