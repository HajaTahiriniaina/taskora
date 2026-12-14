package com.taskora.notification.domain.model;

import java.util.HexFormat;
import java.util.Map;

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
    StringBuilder out = new StringBuilder();
    append(out, value, unescapedSlashes);
    return out.toString();
  }

  private static void append(StringBuilder out, Object value, boolean unescapedSlashes) {
    if (value instanceof String text) {
      appendString(out, text, unescapedSlashes);
    } else if (value instanceof Integer || value instanceof Long) {
      out.append(value);
    } else if (value instanceof Map<?, ?> map) {
      appendObject(out, map, unescapedSlashes);
    } else {
      throw new IllegalArgumentException("Type non pris en charge : " + value.getClass().getName());
    }
  }

  private static void appendObject(StringBuilder out, Map<?, ?> map, boolean unescapedSlashes) {
    out.append('{');
    String separator = "";
    for (Map.Entry<?, ?> entry : map.entrySet()) {
      out.append(separator);
      appendString(out, String.valueOf(entry.getKey()), unescapedSlashes);
      out.append(':');
      Object value = entry.getValue();
      if (value == null) {
        throw new IllegalArgumentException("Valeur nulle.");
      }
      append(out, value, unescapedSlashes);
      separator = ",";
    }
    out.append('}');
  }

  private static void appendString(StringBuilder out, String text, boolean unescapedSlashes) {
    out.append('"');
    for (int i = 0; i < text.length(); i++) {
      appendChar(out, text.charAt(i), unescapedSlashes);
    }
    out.append('"');
  }

  private static void appendChar(StringBuilder out, char c, boolean unescapedSlashes) {
    switch (c) {
      case '"' -> out.append("\\\"");
      case '\\' -> out.append("\\\\");
      case '/' -> out.append(unescapedSlashes ? "/" : "\\/");
      case '\b' -> out.append("\\b");
      case '\t' -> out.append("\\t");
      case '\n' -> out.append("\\n");
      case '\f' -> out.append("\\f");
      case '\r' -> out.append("\\r");
      default -> {
        // U+2028 et U+2029 restent échappés malgré JSON_UNESCAPED_UNICODE.
        if (c < 0x20 || c == 0x2028 || c == 0x2029) {
          out.append("\\u").append(HexFormat.of().toHexDigits(c));
        } else {
          out.append(c);
        }
      }
    }
  }
}
