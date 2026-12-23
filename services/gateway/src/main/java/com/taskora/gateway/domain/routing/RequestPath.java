package com.taskora.gateway.domain.routing;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Normalisation d'un chemin brut comme le fait nginx pour {@code $uri} : décodage des {@code %XX}
 * (une seule fois), fusion des {@code /} répétés, résolution de {@code .} et {@code ..}.
 */
public final class RequestPath {
  private static final int MAX_DECODINGS = 5;

  private RequestPath() {}

  /**
   * Décode une fois et normalise.
   *
   * @param rawPath chemin brut de la requête (sans chaîne de requête)
   * @return le chemin décodé et normalisé, qui commence par {@code /}
   */
  public static String decodedNormalized(String rawPath) {
    return normalize(percentDecode(rawPath));
  }

  /**
   * Forme canonique pour les interdictions : décodage répété jusqu'à stabilité, suppression des
   * paramètres de chemin ({@code ;x=1}), puis normalisation.
   *
   * @param rawPath chemin brut de la requête
   * @return le chemin le plus « nu » que puisse atteindre un amont
   */
  public static String canonical(String rawPath) {
    String current = rawPath;
    for (int i = 0; i < MAX_DECODINGS; i++) {
      String next = percentDecode(current);
      if (next.equals(current)) {
        break;
      }
      current = next;
    }
    String[] segments = current.split("/", -1);
    for (int i = 0; i < segments.length; i++) {
      int semicolon = segments[i].indexOf(';');
      if (semicolon >= 0) {
        segments[i] = segments[i].substring(0, semicolon);
      }
    }
    return normalize(String.join("/", segments));
  }

  private static String normalize(String path) {
    Deque<String> kept = new ArrayDeque<>();
    for (String segment : path.split("/", -1)) {
      if (segment.isEmpty() || ".".equals(segment)) {
        continue;
      }
      if ("..".equals(segment)) {
        kept.pollLast();
        continue;
      }
      kept.addLast(segment);
    }
    boolean trailing = path.endsWith("/") || path.endsWith("/.") || path.endsWith("/..");
    return "/" + String.join("/", kept) + (trailing && !kept.isEmpty() ? "/" : "");
  }

  private static String percentDecode(String text) {
    if (text.indexOf('%') < 0) {
      return text;
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream(text.length());
    int i = 0;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (c == '%'
          && i + 2 < text.length()
          && hex(text.charAt(i + 1)) >= 0
          && hex(text.charAt(i + 2)) >= 0) {
        out.write(hex(text.charAt(i + 1)) * 16 + hex(text.charAt(i + 2)));
        i += 3;
      } else {
        byte[] bytes = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        out.write(bytes, 0, bytes.length);
        i++;
      }
    }
    return out.toString(StandardCharsets.UTF_8);
  }

  private static int hex(char c) {
    return Character.digit(c, 16);
  }
}
