package com.taskora.imports.domain.trello;

import com.taskora.imports.domain.model.ImportValidationException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Fonctions de PHP dont dépend la parité de l'import. */
public final class PhpString {
  private PhpString() {}

  /**
   * {@code trim($s)} : espace, tabulation, saut de ligne, retour chariot, NUL, tabulation
   * verticale.
   *
   * @param value chaîne
   * @return chaîne rognée
   */
  public static String trim(String value) {
    int start = 0;
    int end = value.length();
    while (start < end && isTrimmed(value.charAt(start))) {
      start++;
    }
    while (end > start && isTrimmed(value.charAt(end - 1))) {
      end--;
    }
    return value.substring(start, end);
  }

  /**
   * {@code mb_substr($s, 0, $length)} : points de code. Le coût ne dépend que de la longueur
   * gardée, jamais de celle de {@code value}, qui peut être un texte partagé entre des milliers
   * d'éléments.
   *
   * @param value chaîne
   * @param length nombre maximal de points de code
   * @return préfixe
   */
  public static String prefix(String value, int length) {
    if (value.length() <= length) {
      return value;
    }
    int end = 0;
    for (int kept = 0; kept < length && end < value.length(); kept++) {
      end += Character.charCount(value.codePointAt(end));
    }
    return value.substring(0, end);
  }

  /**
   * Vérité d'une chaîne en PHP : {@code ""} et {@code "0"} sont fausses.
   *
   * @param value chaîne
   * @return vrai si PHP la tient pour vraie
   */
  public static boolean truthy(String value) {
    return !value.isEmpty() && !"0".equals(value);
  }

  /**
   * {@code (string) $value} d'une valeur JSON scalaire.
   *
   * @param value valeur
   * @return chaîne
   * @throws ImportValidationException tableau ou objet (EI2)
   */
  public static String of(@Nullable Object value) {
    if (value == null) {
      return "";
    }
    if (value instanceof String text) {
      return text;
    }
    if (value instanceof Boolean bool) {
      return bool ? "1" : "";
    }
    if (value instanceof BigDecimal decimal) {
      return decimal(decimal);
    }
    if (value instanceof Number number) {
      return number.toString();
    }
    throw ImportValidationException.notAnExport();
  }

  private static String decimal(BigDecimal value) {
    try {
      BigDecimal plain = value.stripTrailingZeros();
      // Un exposant démesuré développé en toutes lettres saturerait la mémoire.
      long exponent = Math.abs((long) plain.scale());
      // Aux limites de BigDecimal, la clé n'a plus de sens (ID5).
      if (exponent >= Integer.MAX_VALUE) {
        throw ImportValidationException.notAnExport();
      }
      return exponent < 100 ? plain.toPlainString() : plain.toString();
    } catch (ArithmeticException | NumberFormatException e) {
      // Exposant hors des bornes de BigDecimal (ID5).
      throw ImportValidationException.notAnExport();
    }
  }

  /**
   * {@code empty($value)} d'une valeur JSON.
   *
   * @param value valeur
   * @return vrai si PHP la tient pour vide
   */
  public static boolean empty(@Nullable Object value) {
    if (value == null) {
      return true;
    }
    if (value instanceof String text) {
      return !truthy(text);
    }
    if (value instanceof Boolean bool) {
      return !bool;
    }
    if (value instanceof BigDecimal decimal) {
      return decimal.signum() == 0;
    }
    if (value instanceof BigInteger integer) {
      return integer.signum() == 0;
    }
    if (value instanceof Number number) {
      return number.longValue() == 0;
    }
    if (value instanceof Map<?, ?> map) {
      return map.isEmpty();
    }
    return value instanceof List<?> list && list.isEmpty();
  }

  private static boolean isTrimmed(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0 || c == 0x0B;
  }
}
