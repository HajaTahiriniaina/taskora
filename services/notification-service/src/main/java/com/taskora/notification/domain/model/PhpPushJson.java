package com.taskora.notification.domain.model;

/** {@code json_encode} de PHP avec {@code JSON_UNESCAPED_UNICODE} (N-ADR-8 point 3). */
public final class PhpPushJson {

  private PhpPushJson() {}

  /**
   * Encode une valeur.
   *
   * @param value chaîne, entier ({@code Integer}, {@code Long}) ou {@code Map} ordonnée de ces
   *     types
   * @param unescapedSlashes {@code JSON_UNESCAPED_SLASHES}
   * @return texte JSON
   */
  public static String encode(Object value, boolean unescapedSlashes) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
