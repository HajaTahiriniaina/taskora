package com.taskora.board.adapter.in.web;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * En-tête {@code If-None-Match} (RFC 9110 §13.1.2) : comparaison faible, liste ou {@code *}. Une
 * valeur mal formée est ignorée à partir du défaut : la réponse est alors complète.
 */
final class IfNoneMatch {
  private static final Pattern ENTRY =
      Pattern.compile("\\G[ \\t,]*+(?:W/)?(\"[^\"]*+\")[ \\t]*+(?=,|$)");

  private IfNoneMatch() {}

  /**
   * Dit si le client a déjà cette version.
   *
   * @param values lignes {@code If-None-Match} de la requête
   * @param etag {@code ETag} fort de la version actuelle, guillemets compris
   * @return {@code true} si une ligne la désigne
   */
  static boolean matches(List<String> values, String etag) {
    for (String value : values) {
      if ("*".equals(value.strip())) {
        return true;
      }
      Matcher entries = ENTRY.matcher(value);
      while (entries.find()) {
        if (etag.equals(entries.group(1))) {
          return true;
        }
      }
    }
    return false;
  }
}
