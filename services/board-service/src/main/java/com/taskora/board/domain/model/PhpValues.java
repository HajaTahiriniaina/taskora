package com.taskora.board.domain.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Conversions de PHP reproduites par des fonctions pures (B-ADR-14 point 2) : {@code (int)} /
 * {@code intval}, {@code (array)}, valeurs « falsy ». Les valeurs d'entrée sont celles d'un JSON
 * décodé : {@code null}, {@link Boolean}, {@link Number} (entiers et flottants), {@link String},
 * {@link List} (tableau JSON), {@link java.util.Map} (objet JSON, que {@code json_decode(…, true)}
 * rend comme un tableau associatif).
 */
public final class PhpValues {
  private static final BigDecimal TWO_POW_63 = new BigDecimal(BigInteger.ONE.shiftLeft(63));

  private PhpValues() {}

  /**
   * {@code (int) $value} sur 64 bits : {@code null} → 0, booléen → 0 ou 1, flottant tronqué vers
   * zéro, chaîne numérique lue en tête (espaces initiaux permis, exposant permis, sinon 0), tableau
   * vide → 0 et tableau non vide → 1.
   *
   * @param value valeur décodée
   * @return entier de PHP
   */
  public static long toInt(@Nullable Object value) {
    return switch (value) {
      case null -> 0L;
      case Boolean b -> b ? 1L : 0L;
      case Long l -> l;
      case Integer i -> i;
      case Short sh -> sh;
      case Byte by -> by;
      case BigInteger big -> big.longValue();
      case BigDecimal dec -> dec.toBigInteger().longValue();
      case Number n -> floatToInt(n.doubleValue());
      case String s -> stringToInt(s);
      case List<?> list -> list.isEmpty() ? 0L : 1L;
      case Map<?, ?> map -> map.isEmpty() ? 0L : 1L;
      default -> 1L;
    };
  }

  /** Flottant → entier : tronqué, modulo 2^64 hors bornes (PHP 8), 0 pour NaN et l'infini. */
  private static long floatToInt(double d) {
    if (Double.isNaN(d) || Double.isInfinite(d)) {
      return 0L;
    }
    if (Math.abs(d) < 0x1p63) {
      return (long) d;
    }
    // Hors bornes : valeur exacte = mantisse × 2^shift (entier), PHP garde ses 64 bits de poids
    // faible (arithmétique modulo 2^64).
    long bits = Double.doubleToRawLongBits(d);
    int shift = (int) ((bits >>> 52) & 0x7FF) - 1075;
    long mantissa = (bits & 0xFFFFFFFFFFFFFL) | (1L << 52);
    long magnitude = shift >= Long.SIZE ? 0L : mantissa << shift;
    return d < 0 ? -magnitude : magnitude;
  }

  /** Chaîne → entier : préfixe numérique, saturé aux bornes des entiers 64 bits. */
  private static long stringToInt(String raw) {
    int lead = 0;
    while (lead < raw.length() && isPhpSpace(raw.charAt(lead))) {
      lead++;
    }
    String s = raw.substring(lead);
    int n = s.length();
    int i = 0;
    if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
      i++;
    }
    int intStart = i;
    while (i < n && isDigit(s.charAt(i))) {
      i++;
    }
    int intDigits = i - intStart;
    boolean isFloat = false;
    int fracDigits = 0;
    if (i < n && s.charAt(i) == '.') {
      int j = i + 1;
      while (j < n && isDigit(s.charAt(j))) {
        j++;
      }
      fracDigits = j - i - 1;
      if (intDigits > 0 || fracDigits > 0) {
        isFloat = true;
        i = j;
      }
    }
    if (intDigits == 0 && fracDigits == 0) {
      return 0L;
    }
    int exp = exponentEnd(s, i);
    if (exp > i) {
      isFloat = true;
      i = exp;
    }
    String prefix = s.substring(0, i);
    if (!isFloat) {
      return saturatedInteger(prefix);
    }
    double d = Double.parseDouble(prefix);
    if (Double.isNaN(d) || Double.isInfinite(d)) {
      return 0L;
    }
    if (d >= TWO_POW_63.doubleValue()) {
      return Long.MAX_VALUE;
    }
    if (d <= -TWO_POW_63.doubleValue()) {
      return Long.MIN_VALUE;
    }
    return (long) d;
  }

  /** Fin de l'exposant ({@code e}, signe facultatif, chiffres) commençant en {@code from}. */
  private static int exponentEnd(String s, int from) {
    int n = s.length();
    if (from >= n || (s.charAt(from) != 'e' && s.charAt(from) != 'E')) {
      return from;
    }
    int j = from + 1;
    if (j < n && (s.charAt(j) == '+' || s.charAt(j) == '-')) {
      j++;
    }
    int digits = j;
    while (j < n && isDigit(s.charAt(j))) {
      j++;
    }
    return j > digits ? j : from;
  }

  private static long saturatedInteger(String signedDigits) {
    BigInteger big =
        new BigInteger(signedDigits.startsWith("+") ? signedDigits.substring(1) : signedDigits);
    if (big.bitLength() > 63) {
      return big.signum() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
    }
    return big.longValue();
  }

  private static boolean isPhpSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0x0B || c == '\f';
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  /**
   * {@code (array) $value}, vu comme la suite des valeurs itérées par {@code foreach} : {@code
   * null} → vide, scalaire → une valeur, tableau JSON → ses éléments, objet JSON → ses valeurs dans
   * l'ordre.
   *
   * @param value valeur décodée
   * @return valeurs du tableau
   */
  public static List<@Nullable Object> toArray(@Nullable Object value) {
    List<@Nullable Object> out = new ArrayList<>();
    switch (value) {
      case null -> {
        // (array) null === []
      }
      case List<?> list -> out.addAll(list);
      case Map<?, ?> map -> out.addAll(map.values());
      default -> out.add(value);
    }
    return out;
  }

  /**
   * Valeur « falsy » de PHP : {@code null}, {@code false}, {@code 0}, {@code 0.0} (et {@code
   * -0.0}), {@code ""}, {@code "0"}, tableau vide (un objet JSON vide aussi : PHP le décode en
   * {@code []}).
   *
   * @param value valeur décodée
   * @return vrai si PHP la juge fausse
   */
  public static boolean isFalsy(@Nullable Object value) {
    return switch (value) {
      case null -> true;
      case Boolean b -> !b;
      case Double d -> d == 0.0;
      case Float f -> f == 0.0f;
      case BigDecimal dec -> dec.signum() == 0;
      case BigInteger big -> big.signum() == 0;
      case Number n -> n.longValue() == 0L;
      case String s -> s.isEmpty() || "0".equals(s);
      case List<?> list -> list.isEmpty();
      case Map<?, ?> map -> map.isEmpty();
      default -> false;
    };
  }
}
