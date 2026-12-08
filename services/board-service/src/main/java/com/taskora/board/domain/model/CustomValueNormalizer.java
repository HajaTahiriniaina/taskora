package com.taskora.board.domain.model;

import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Normalisation d'une valeur de champ personnalisé (SetCustomValueRequest du contrat ; {@code
 * CardController::normalizeValue} et {@code ::displayValue} de Symfony, avec H1, H2, H4 et les 500
 * de Symfony devenues 400). Fonction pure, sans cadriciel ; prouvée par l'oracle PHP ({@code
 * php-oracle/t3-values.json}).
 */
public final class CustomValueNormalizer {

  /** 400 : valeur d'un champ {@code number} refusée (infini compris). */
  public static final String NOT_NUMERIC = "Valeur numérique attendue.";

  /** 400 : valeur d'un champ {@code select} qui n'est l'id d'aucune option. */
  public static final String UNKNOWN_OPTION = "Option inconnue.";

  /** 400 : valeur d'un champ {@code url} refusée par {@code FILTER_VALIDATE_URL}. */
  public static final String INVALID_URL = "URL invalide.";

  /** Champ de la requête. */
  private static final String VALUE = "value";

  /** Longueur maximale d'un texte, en points de code ({@code mb_substr($v, 0, 2000)}). */
  private static final int TEXT_MAX = 2000;

  /** Largeur maximale de la valeur affichée ({@code mb_strimwidth($v, 0, 80, '…')}). */
  private static final int DISPLAY_WIDTH = 80;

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
    if (value == null || "".equals(value)) {
      return new Clear();
    }
    return switch (type) {
      case NUMBER -> number(value);
      case CHECKBOX -> checkbox(value);
      case DATE -> date(value);
      case SELECT -> select(options, value);
      case URL -> url(value);
      case TEXT -> text(value);
    };
  }

  private static Set text(Object value) {
    String text = PhpString.truncate(requireString(value), TEXT_MAX);
    String display = PhpDisplayWidth.trim(text, DISPLAY_WIDTH);
    return new Set(PhpJsonEncoder.encode(text), display);
  }

  private static Set url(Object value) {
    String url = requireString(value);
    if (!PhpUrlValidator.isValid(url)) {
      throw new ValidationException(INVALID_URL);
    }
    return new Set(PhpJsonEncoder.encode(url), PhpDisplayWidth.trim(url, DISPLAY_WIDTH));
  }

  private static Set checkbox(Object value) {
    if (!(value instanceof Boolean checked)) {
      throw new ValidationException(DomainMessages.notBoolean(VALUE));
    }
    return new Set(PhpJsonEncoder.encode(checked), checked ? "Oui" : "Non");
  }

  private static Set date(Object value) {
    if (!(value instanceof String text)) {
      throw new ValidationException(DomainMessages.INVALID_DATE);
    }
    CustomValueDate date =
        CustomValueDate.parse(text)
            .orElseThrow(() -> new ValidationException(DomainMessages.INVALID_DATE));
    return new Set(PhpJsonEncoder.encode(date.iso()), date.display());
  }

  private static Set select(List<CustomFieldOptions.Option> options, Object value) {
    if (!(value instanceof String id)) {
      throw new ValidationException(UNKNOWN_OPTION);
    }
    @Nullable String label = null;
    for (CustomFieldOptions.Option option : options) {
      if (option.id().equals(id)) {
        // array_column($options, 'label', 'id') : la dernière option de même id l'emporte.
        label = option.label();
      }
    }
    if (label == null) {
      throw new ValidationException(UNKNOWN_OPTION);
    }
    return new Set(PhpJsonEncoder.encode(id), label);
  }

  private static Set number(Object value) {
    Number number = PhpNumber.of(value).orElseThrow(() -> new ValidationException(NOT_NUMERIC));
    String display;
    if (number instanceof Double d) {
      if (!Double.isFinite(d)) {
        // json_encode échoue (Doctrine : 500 chez Symfony) : 400 ici (§1.4 point 7).
        throw new ValidationException(NOT_NUMERIC);
      }
      display = PhpFloatFormat.display(d);
    } else {
      display = number.toString();
    }
    return new Set(PhpJsonEncoder.encode(number), PhpDisplayWidth.trim(display, DISPLAY_WIDTH));
  }

  private static String requireString(Object value) {
    if (value instanceof String text) {
      return text;
    }
    throw new ValidationException(DomainMessages.notString(VALUE));
  }
}
