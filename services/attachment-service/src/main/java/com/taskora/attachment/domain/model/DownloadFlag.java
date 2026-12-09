package com.taskora.attachment.domain.model;

import java.util.Locale;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Paramètre {@code download} de {@code /uploads/{clé}} : {@code InputBag::getBoolean('download')}
 * lu sur la chaîne de requête brute avec les règles de {@code parse_str} et de {@code
 * FILTER_VALIDATE_BOOL} (A-ATT-13 point 3, oracle O15).
 */
public enum DownloadFlag {
  /** Téléchargement forcé ({@code 1}, {@code true}, {@code on}, {@code yes}). */
  TRUE,
  /** Affichage permis (absent, vide, {@code 0}, {@code false}, {@code off}, {@code no}). */
  FALSE,
  /** Valeur refusée ou tableau : 400. */
  INVALID;

  private static final String NAME = "download";

  /**
   * Analyse la chaîne de requête brute.
   *
   * @param rawQuery chaîne de requête sans le {@code ?}, ou nul
   * @return décision
   */
  public static DownloadFlag parse(@Nullable String rawQuery) {
    if (rawQuery == null) {
      return FALSE;
    }
    // parse_str : la dernière occurrence de la clé l'emporte, qu'elle soit scalaire ou tableau.
    DownloadFlag result = FALSE;
    int start = 0;
    while (start <= rawQuery.length()) {
      int amp = rawQuery.indexOf('&', start);
      int end = amp < 0 ? rawQuery.length() : amp;
      DownloadFlag seen = pair(rawQuery, start, end);
      if (seen != null) {
        result = seen;
      }
      start = end + 1;
    }
    return result;
  }

  /** Décision d'un couple {@code clé=valeur}, ou nul s'il ne concerne pas {@code download}. */
  private static @Nullable DownloadFlag pair(String query, int start, int end) {
    int eq = query.indexOf('=', start);
    boolean hasValue = eq >= 0 && eq < end;
    String key = decode(query, start, hasValue ? eq : end);
    int first = 0;
    while (first < key.length() && key.charAt(first) == ' ') {
      first++;
    }
    if (!key.startsWith(NAME, first)) {
      return null;
    }
    String rest = key.substring(first + NAME.length());
    if (rest.isEmpty()) {
      return hasValue ? validate(decode(query, eq + 1, end)) : FALSE;
    }
    // download[...] : tableau si le crochet fermant existe, sinon la clé devient « download_… ».
    return rest.charAt(0) == '[' && rest.indexOf(']') > 0 ? INVALID : null;
  }

  /** {@code FILTER_VALIDATE_BOOL} avec {@code FILTER_NULL_ON_FAILURE}. */
  private static DownloadFlag validate(String value) {
    return switch (trim(value).toLowerCase(Locale.ROOT)) {
      case "1", "true", "on", "yes" -> TRUE;
      case "", "0", "false", "off", "no" -> FALSE;
      default -> INVALID;
    };
  }

  /** Espaces de bord retirés par le filtre de PHP : espace, tabulation, CR, LF et VT. */
  private static String trim(String value) {
    int start = 0;
    int end = value.length();
    while (start < end && isFilterSpace(value.charAt(start))) {
      start++;
    }
    while (end > start && isFilterSpace(value.charAt(end - 1))) {
      end--;
    }
    return value.substring(start, end);
  }

  private static boolean isFilterSpace(char c) {
    return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0B;
  }

  /**
   * {@code urldecode} de PHP : {@code +} devient une espace, {@code %xx} un octet (un {@code %} mal
   * formé reste tel quel). Chaque octet devient un caractère : seule la comparaison ASCII compte.
   */
  private static String decode(String s, int start, int end) {
    StringBuilder out = new StringBuilder(end - start);
    int i = start;
    while (i < end) {
      char c = s.charAt(i);
      int high = c == '%' && i + 2 < end ? hexDigit(s.charAt(i + 1)) : -1;
      int low = high < 0 ? -1 : hexDigit(s.charAt(i + 2));
      if (low >= 0) {
        out.append((char) (high * 16 + low));
        i += 3;
      } else {
        out.append(c == '+' ? ' ' : c);
        i++;
      }
    }
    return out.toString();
  }

  /** Valeur d'un chiffre hexadécimal ASCII, ou -1. */
  private static int hexDigit(char c) {
    if (c >= '0' && c <= '9') {
      return c - '0';
    }
    if (c >= 'a' && c <= 'f') {
      return c - 'a' + 10;
    }
    return c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
  }
}
