package com.taskora.attachment.adapter.in.web;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Corps JSON identique à celui de {@code JsonResponse} de Symfony, soit {@code json_encode($data,
 * 15)} ({@code JSON_HEX_TAG | JSON_HEX_APOS | JSON_HEX_AMP | JSON_HEX_QUOT}), sans espace (contrat,
 * règle « Corps JSON ») : {@code " & ' < >} en {@code \\uXXXX} majuscules, {@code /} et la barre
 * oblique inverse échappés, tout caractère non ASCII et les autres contrôles en {@code \\uxxxx}
 * minuscules, {@code DEL} tel quel.
 *
 * <p>Distinct de {@code PhpJsonEncoder}, qui reproduit l'encodage de Doctrine (sans ces options).
 */
public final class JsonResponseBody {
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private JsonResponseBody() {}

  /**
   * Encode le corps d'une réponse, dans l'ordre d'insertion de la table.
   *
   * @param body table ordonnée ; valeurs chaîne, {@code Integer} ou {@code Long}
   * @return octets UTF-8 ; {@code []} pour une table vide, comme {@code json_encode}
   * @throws IllegalArgumentException valeur nulle ou d'un autre type, ou chaîne qui n'est pas de
   *     l'UTF-16 valide ({@code json_encode} échoue de même sur cette chaîne)
   */
  public static byte[] encode(Map<String, ?> body) {
    if (body.isEmpty()) {
      return "[]".getBytes(StandardCharsets.UTF_8);
    }
    StringBuilder out = new StringBuilder("{");
    String separator = "";
    for (Map.Entry<String, ?> entry : body.entrySet()) {
      out.append(separator);
      separator = ",";
      string(out, entry.getKey());
      out.append(':');
      value(out, entry.getValue());
    }
    return out.append('}').toString().getBytes(StandardCharsets.UTF_8);
  }

  private static void value(StringBuilder out, @Nullable Object value) {
    switch (value) {
      case String s -> string(out, s);
      case Integer i -> out.append(i.intValue());
      case Long l -> out.append(l.longValue());
      case null, default ->
          throw new IllegalArgumentException(
              "Type non encodable en JSON : "
                  + (value == null ? "null" : value.getClass().getName()));
    }
  }

  private static void string(StringBuilder out, String s) {
    out.append('"');
    // Par point de code : un substitut isolé reste dans la plage des substituts.
    s.codePoints().forEach(codePoint -> codePoint(out, codePoint));
    out.append('"');
  }

  private static void codePoint(StringBuilder out, int c) {
    switch (c) {
      // Ces trois codes n'ont pas de chiffre hexadécimal alphabétique : casse indifférente.
      case '"', '&', '\'' -> unicode(out, (char) c);
      case '<' -> out.append("\\u003C");
      case '>' -> out.append("\\u003E");
      case '\\' -> out.append("\\\\");
      case '/' -> out.append("\\/");
      case '\b' -> out.append("\\b");
      case '\f' -> out.append("\\f");
      case '\n' -> out.append("\\n");
      case '\r' -> out.append("\\r");
      case '\t' -> out.append("\\t");
      default -> {
        if (c >= 0x20 && c < 0x80) {
          out.append((char) c);
        } else if (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE) {
          throw new IllegalArgumentException("Chaîne non encodable en JSON (UTF-16 invalide)");
        } else {
          for (char unit : Character.toChars(c)) {
            unicode(out, unit);
          }
        }
      }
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
