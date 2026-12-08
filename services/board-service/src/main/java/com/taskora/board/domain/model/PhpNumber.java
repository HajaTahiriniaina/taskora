package com.taskora.board.domain.model;

import java.math.BigInteger;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * {@code is_numeric($v) ? $v + 0 : …} de PHP 8 (B-ADR-15 point 2). Le résultat est un entier PHP
 * ({@code Long}, 64 bits) ou un flottant ({@code Double}) ; <b>aucun entier ne transite par un
 * {@code double}</b>.
 *
 * <ul>
 *   <li>entier JSON ({@code Integer}, {@code Long}) : tel quel ; {@code BigInteger} hors des 64
 *       bits : flottant arrondi depuis son écriture décimale (comme {@code json_decode}) ;
 *   <li>flottant JSON ({@code Double}) : {@code v + 0} ({@code -0.0} devient {@code 0.0}) ;
 *   <li>chaîne numérique de PHP 8 : blancs ({@code " \t\n\r\v\f"}) de tête et de queue, signe,
 *       chiffres, point décimal, exposant ; littéral entier dans les bornes de 64 bits → entier,
 *       sinon flottant ({@link Double#parseDouble}, arrondi correct comme {@code zend_strtod}) ;
 *   <li>tout autre type ou texte → vide.
 * </ul>
 *
 * <p>Un flottant infini (« 1e400 ») est rendu tel quel : c'est à l'appelant de le refuser.
 */
public final class PhpNumber {
  private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
  private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);
  private static final int MAX_LONG_DIGITS = 19;

  private PhpNumber() {}

  /**
   * Valeur numérique de PHP.
   *
   * @param value valeur JSON reçue
   * @return {@code Long} ou {@code Double}, ou vide si {@code is_numeric} est faux
   */
  public static Optional<Number> of(@Nullable Object value) {
    return switch (value) {
      case Integer i -> Optional.of((long) i);
      case Long l -> Optional.of(l);
      case BigInteger big -> Optional.of(integer(big));
      case Double d -> Optional.of(d + 0.0);
      case String s -> parse(s);
      case null, default -> Optional.empty();
    };
  }

  private static Number integer(BigInteger big) {
    if (big.compareTo(LONG_MIN) >= 0 && big.compareTo(LONG_MAX) <= 0) {
      return big.longValue();
    }
    return Double.parseDouble(big.toString());
  }

  private static Optional<Number> parse(String s) {
    int start = 0;
    int end = s.length();
    while (start < end && isWhitespace(s.charAt(start))) {
      start++;
    }
    while (end > start && isWhitespace(s.charAt(end - 1))) {
      end--;
    }
    String core = s.substring(start, end);
    int i = 0;
    int n = core.length();
    if (i < n && (core.charAt(i) == '+' || core.charAt(i) == '-')) {
      i++;
    }
    int intDigits = 0;
    while (i < n && isDigit(core.charAt(i))) {
      i++;
      intDigits++;
    }
    boolean integral = true;
    int fracDigits = 0;
    if (i < n && core.charAt(i) == '.') {
      integral = false;
      i++;
      while (i < n && isDigit(core.charAt(i))) {
        i++;
        fracDigits++;
      }
    }
    if (intDigits == 0 && fracDigits == 0) {
      return Optional.empty();
    }
    if (i < n && (core.charAt(i) == 'e' || core.charAt(i) == 'E')) {
      integral = false;
      i++;
      if (i < n && (core.charAt(i) == '+' || core.charAt(i) == '-')) {
        i++;
      }
      int expDigits = 0;
      while (i < n && isDigit(core.charAt(i))) {
        i++;
        expDigits++;
      }
      if (expDigits == 0) {
        return Optional.empty();
      }
    }
    if (i != n) {
      return Optional.empty();
    }
    if (integral) {
      String digits = core.charAt(0) == '+' ? core.substring(1) : core;
      int first = digits.charAt(0) == '-' ? 1 : 0;
      while (first < digits.length() - 1 && digits.charAt(first) == '0') {
        first++;
      }
      if (digits.length() - first > MAX_LONG_DIGITS) {
        // Au-delà de 19 chiffres significatifs : hors des 64 bits (PHP passe en flottant).
        return Optional.of(Double.parseDouble(core) + 0.0);
      }
      return Optional.of(integer(new BigInteger(digits)));
    }
    return Optional.of(Double.parseDouble(core) + 0.0);
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  private static boolean isWhitespace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\f';
  }
}
