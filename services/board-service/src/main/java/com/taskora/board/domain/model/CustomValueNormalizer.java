package com.taskora.board.domain.model;

import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Normalisation d'une valeur de champ personnalisé (SetCustomValueRequest du contrat ; {@code
 * CardController::normalizeValue} et {@code ::displayValue} de Symfony, avec H1, H2, H4 et les 500
 * de Symfony devenues 400). Fonction pure, sans cadriciel ; prouvée par l'oracle PHP ({@code
 * php-oracle/t3-values.json}).
 */
public final class CustomValueNormalizer {

  /** Résultat : effacement ou valeur à écrire. */
  public sealed interface Result permits Clear, Set {}

  /** Effacement ({@code value} absente, {@code null} ou {@code ""}). */
  public record Clear() implements Result {}

  /**
   * Valeur à écrire.
   *
   * @param storedJson texte de {@code custom_field_value.value}, encodé comme Doctrine (R5)
   * @param display valeur affichée ({@code field_set}) : libellé de la dernière option portant
   *     l'id, {@code Oui}/{@code Non}, {@code JJ/MM/AAAA}, sinon {@code mb_strimwidth} de PHP (80)
   */
  public record Set(String storedJson, String display) implements Result {}

  private CustomValueNormalizer() {}

  /**
   * Normalise la valeur reçue selon le type du champ.
   *
   * @param type type du champ
   * @param options options du champ (seules celles qui portent un id ; utiles au type {@code
   *     select})
   * @param value valeur JSON reçue (chaîne, {@code Boolean}, {@code Integer}, {@code BigInteger},
   *     {@code Double}, liste, table ou {@code null})
   * @return effacement ou valeur à écrire
   * @throws com.taskora.board.domain.exception.ValidationException valeur refusée (message exact du
   *     contrat)
   */
  public static Result normalize(
      CustomFieldType type, List<CustomFieldOptions.Option> options, @Nullable Object value) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
