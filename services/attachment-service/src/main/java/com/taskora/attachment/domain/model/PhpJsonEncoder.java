package com.taskora.attachment.domain.model;

import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Encodage JSON identique au type {@code json} de Doctrine DBAL 4 (R5, B-ADR-15 point 3). Copie
 * prévue de {@code
 * services/board-service/src/main/java/com/taskora/board/domain/model/PhpJsonEncoder.java}
 * (A-ATT-5), mention d'origine à reprendre par BackCodeur.
 */
public final class PhpJsonEncoder {
  private PhpJsonEncoder() {}

  /**
   * Encode une valeur (chaîne, booléen, entier, flottant, {@code null}, liste ou table ordonnée).
   *
   * @param value valeur
   * @return texte JSON
   * @throws IllegalArgumentException type non encodable, flottant infini ou NaN, UTF-16 invalide
   */
  public static String encode(@Nullable Object value) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
