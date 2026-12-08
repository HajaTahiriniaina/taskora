/*
 * Copie de services/board-service/src/main/java/com/taskora/board/domain/model/PhpJsonEncoder.java
 * (board-service, commit b62a1b0ceafacf87e6e1a3993cde07491204c545), A-ATT-5 : copie plutôt que
 * module partagé tant que board-service est gelé (PR #30). Seule la ligne package diffère ;
 * toute correction est à reporter dans les deux copies (job attachment-quality).
 */

package com.taskora.attachment.domain.model;

import java.util.List;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Encodage JSON identique au type {@code json} de Doctrine DBAL 4 (R5 corrigée, B-ADR-15 point 3 :
 * {@code json_encode($v, JSON_THROW_ON_ERROR | JSON_PRESERVE_ZERO_FRACTION)}, {@code
 * serialize_precision = -1}) : {@code /} échappé, tout point de code non ASCII en {@code \\uXXXX}
 * minuscules (paires de substitution comprises), table vide encodée {@code []}, {@code true}/{@code
 * false}/{@code null} littéraux, entiers en décimal (jamais par un {@code double}), flottants au
 * format de PHP ({@link PhpFloatFormat#json(double)} : {@code 1000.0}, {@code 1.0e+20}), listes
 * {@code [a,b]}. Les chaînes et les tables de l'historique s'encodent comme avant (sans option,
 * l'écriture est la même). Tout autre type est refusé, de même que l'infini et NaN ({@code
 * json_encode} échoue). Aucune dépendance à un cadriciel.
 */
public final class PhpJsonEncoder {
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private PhpJsonEncoder() {}

  /**
   * Encode une valeur (chaîne, booléen, entier, flottant, {@code null}, liste ou table ordonnée).
   *
   * @param value valeur
   * @return texte JSON
   * @throws IllegalArgumentException type non encodable, flottant infini ou NaN, ou chaîne qui
   *     n'est pas de l'UTF-16 valide ({@code json_encode} échoue de même)
   */
  public static String encode(@Nullable Object value) {
    StringBuilder out = new StringBuilder();
    write(out, value);
    return out.toString();
  }

  private static void write(StringBuilder out, @Nullable Object value) {
    switch (value) {
      case null -> out.append("null");
      case String s -> string(out, s);
      case Boolean b -> out.append(b ? "true" : "false");
      case Integer i -> out.append(i.intValue());
      case Long l -> out.append(l.longValue());
      case Short s -> out.append(s.shortValue());
      case Byte b -> out.append(b.byteValue());
      case Double d -> out.append(PhpFloatFormat.json(d));
      case Map<?, ?> map -> map(out, map);
      case List<?> list -> list(out, list);
      default ->
          throw new IllegalArgumentException(
              "Type non encodable en JSON : " + value.getClass().getName());
    }
  }

  private static void list(StringBuilder out, List<?> list) {
    out.append('[');
    boolean first = true;
    for (Object item : list) {
      if (!first) {
        out.append(',');
      }
      first = false;
      write(out, item);
    }
    out.append(']');
  }

  private static void map(StringBuilder out, Map<?, ?> map) {
    if (map.isEmpty()) {
      out.append("[]");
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
}
