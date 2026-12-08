package com.taskora.board.domain.model;

import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Type d'un champ personnalisé ({@code CustomField::TYPES} de Symfony, schéma CustomFieldType). */
public enum CustomFieldType {
  /** Texte libre (2 000 points de code). */
  TEXT("text"),
  /** Nombre ({@code is_numeric} puis {@code v + 0} de PHP). */
  NUMBER("number"),
  /** Date ({@code AAAA-MM-JJ}, H2). */
  DATE("date"),
  /** Case à cocher (booléen JSON, H1). */
  CHECKBOX("checkbox"),
  /** Liste d'options (id d'option). */
  SELECT("select"),
  /** URL ({@code FILTER_VALIDATE_URL} de PHP, H4). */
  URL("url");

  private final String code;

  CustomFieldType(String code) {
    this.code = code;
  }

  /**
   * Code stocké dans {@code custom_field.type}.
   *
   * @return code ({@code text}, {@code number}…)
   */
  public String code() {
    return code;
  }

  /**
   * Type d'après la valeur JSON reçue ({@code in_array($type, TYPES, true)} : égalité stricte de
   * chaîne ; toute valeur non chaîne est refusée).
   *
   * @param raw valeur JSON reçue (non {@code null} : l'absence vaut {@code text} chez l'appelant)
   * @return type, ou vide s'il est invalide
   */
  public static Optional<CustomFieldType> fromJson(@Nullable Object raw) {
    return raw instanceof String code ? fromCode(code) : Optional.empty();
  }

  /**
   * Type d'après le code stocké (lecture de {@code custom_field.type}).
   *
   * @param code code stocké
   * @return type, ou vide pour un code inconnu
   */
  public static Optional<CustomFieldType> fromCode(String code) {
    for (CustomFieldType type : values()) {
      if (type.code.equals(code)) {
        return Optional.of(type);
      }
    }
    return Optional.empty();
  }
}
