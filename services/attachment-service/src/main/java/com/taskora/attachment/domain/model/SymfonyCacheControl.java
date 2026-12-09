package com.taskora.attachment.domain.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Rendu de {@code Cache-Control} comme {@code ResponseHeaderBag} : directives triées par ordre
 * alphabétique de leur nom, séparées par {@code ", "} (A-ATT-13 point 5).
 */
public final class SymfonyCacheControl {
  private SymfonyCacheControl() {}

  /**
   * Trie les directives.
   *
   * @param directives directives séparées par des virgules, dans un ordre quelconque
   * @return valeur de l'en-tête, directives triées
   */
  public static String render(String directives) {
    List<String> parts = new ArrayList<>();
    for (String part : directives.split(",")) {
      String directive = part.strip();
      if (!directive.isEmpty()) {
        parts.add(directive);
      }
    }
    parts.sort(Comparator.comparing(SymfonyCacheControl::name));
    return String.join(", ", parts);
  }

  /** Nom de la directive : le texte avant le signe égal. */
  private static String name(String directive) {
    int eq = directive.indexOf('=');
    return eq < 0 ? directive : directive.substring(0, eq);
  }
}
