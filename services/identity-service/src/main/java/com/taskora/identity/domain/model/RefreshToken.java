package com.taskora.identity.domain.model;

import java.util.Optional;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Jeton de rafraîchissement opaque : 256 bits en base64url sans remplissage ; jamais affiché.
 *
 * @param value 43 caractères
 */
public record RefreshToken(String value) {
  private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{43}");

  /**
   * Lit un jeton présenté ; toute autre forme est écartée sans accès à la base.
   *
   * @param raw texte reçu
   * @return jeton, ou vide s'il est mal formé
   */
  public static Optional<RefreshToken> parse(@Nullable String raw) {
    return raw != null && FORMAT.matcher(raw).matches()
        ? Optional.of(new RefreshToken(raw))
        : Optional.empty();
  }

  @Override
  public String toString() {
    return "RefreshToken[***]";
  }
}
