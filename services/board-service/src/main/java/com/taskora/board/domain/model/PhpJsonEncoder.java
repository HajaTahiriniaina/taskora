package com.taskora.board.domain.model;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Encodage JSON identique à {@code json_encode} de PHP sans option (R5) : {@code /} échappé, tout
 * point de code non ASCII en {@code \\uXXXX} minuscules (paires de substitution comprises),
 * flottants entiers sans {@code .0}, tableau vide ou table vide encodés {@code []}, table dont les
 * clés sont {@code "0".."n-1"} encodée comme liste. Aucune dépendance à un cadriciel.
 */
public final class PhpJsonEncoder {
  /** Exposant décimal à partir duquel PHP passe en notation exponentielle (flottants). */
  private static final int EXPONENT_UP = 17;

  /** Exposant décimal en deçà duquel PHP passe en notation exponentielle (flottants). */
  private static final int EXPONENT_DOWN = -4;

  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private PhpJsonEncoder() {}

  /**
   * Encode une valeur (chaîne, nombre, booléen, {@code null}, liste, table ordonnée).
   *
   * @param value valeur
   * @return texte JSON
   * @throws IllegalArgumentException type non encodable, flottant non fini ou chaîne qui n'est pas
   *     de l'UTF-16 valide ({@code json_encode} échoue de même)
   */
  public static String encode(@Nullable Object value) {
    StringBuilder out = new StringBuilder();
    write(out, value);
    return out.toString();
  }

  private static void write(StringBuilder out, @Nullable Object value) {
    switch (value) {
      case null -> out.append("null");
      case Boolean b -> out.append(b ? "true" : "false");
      case String s -> string(out, s);
      case CharSequence cs -> string(out, cs.toString());
      case BigInteger big -> out.append(big);
      case BigDecimal dec -> out.append(number(dec.doubleValue()));
      case Double d -> out.append(number(d));
      case Float f -> out.append(number(f.doubleValue()));
      case Long l -> out.append(l.longValue());
      case Integer i -> out.append(i.intValue());
      case Short sh -> out.append(sh.shortValue());
      case Byte by -> out.append(by.byteValue());
      case Map<?, ?> map -> map(out, map);
      case Iterable<?> items -> list(out, items.iterator());
      default ->
          throw new IllegalArgumentException(
              "Type non encodable en JSON : " + value.getClass().getName());
    }
  }

  private static void list(StringBuilder out, Iterator<?> items) {
    out.append('[');
    boolean first = true;
    while (items.hasNext()) {
      if (!first) {
        out.append(',');
      }
      first = false;
      write(out, items.next());
    }
    out.append(']');
  }

  private static void map(StringBuilder out, Map<?, ?> map) {
    if (isSequential(map)) {
      list(out, map.values().iterator());
      return;
    }
    out.append('{');
    boolean first = true;
    for (Map.Entry<?, ?> entry : map.entrySet()) {
      if (!first) {
        out.append(',');
      }
      first = false;
      string(out, String.valueOf(entry.getKey()));
      out.append(':');
      write(out, entry.getValue());
    }
    out.append('}');
  }

  /** Table vide ou clés {@code 0, 1, …, n-1} dans l'ordre : PHP la voit comme une liste. */
  private static boolean isSequential(Map<?, ?> map) {
    int expected = 0;
    for (Object key : map.keySet()) {
      if (!String.valueOf(key).equals(Integer.toString(expected))) {
        return false;
      }
      expected++;
    }
    return true;
  }

  private static void string(StringBuilder out, String s) {
    out.append('"');
    int n = s.length();
    for (int i = 0; i < n; i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '/' -> out.append("\\/");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20 || c >= 0x80) {
            checkSurrogate(s, i, c);
            unicode(out, c);
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  private static void checkSurrogate(String s, int i, char c) {
    boolean high = Character.isHighSurrogate(c);
    boolean low = Character.isLowSurrogate(c);
    boolean valid =
        (high && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1)))
            || (low && i > 0 && Character.isHighSurrogate(s.charAt(i - 1)));
    if ((high || low) && !valid) {
      throw new IllegalArgumentException("Chaîne non encodable en JSON (UTF-16 invalide)");
    }
  }

  private static void unicode(StringBuilder out, char c) {
    out.append("\\u")
        .append(HEX[(c >> 12) & 0xF])
        .append(HEX[(c >> 8) & 0xF])
        .append(HEX[(c >> 4) & 0xF])
        .append(HEX[c & 0xF]);
  }

  /**
   * Flottant comme PHP ({@code serialize_precision = -1}) : plus court aller-retour, sans {@code
   * .0} pour un entier, notation {@code 1.0e+25} hors de {@code [1e-4, 1e17[}.
   */
  private static String number(double d) {
    if (Double.isNaN(d) || Double.isInfinite(d)) {
      throw new IllegalArgumentException("Flottant non fini non encodable en JSON");
    }
    if (d == 0.0) {
      return 1 / d < 0 ? "-0" : "0";
    }
    BigDecimal shortest = new BigDecimal(Double.toString(Math.abs(d))).stripTrailingZeros();
    String digits = shortest.unscaledValue().toString();
    int exponent = digits.length() - 1 - shortest.scale();
    String sign = d < 0 ? "-" : "";
    if (exponent < EXPONENT_DOWN || exponent >= EXPONENT_UP) {
      String fraction = digits.length() > 1 ? digits.substring(1) : "0";
      return sign
          + digits.charAt(0)
          + "."
          + fraction
          + "e"
          + (exponent < 0 ? "-" : "+")
          + Math.abs(exponent);
    }
    if (exponent < 0) {
      return sign + "0." + "0".repeat(-exponent - 1) + digits;
    }
    if (digits.length() <= exponent + 1) {
      return sign + digits + "0".repeat(exponent + 1 - digits.length());
    }
    return sign + digits.substring(0, exponent + 1) + "." + digits.substring(exponent + 1);
  }
}
