package com.taskora.attachment.domain.model;

/**
 * Rendu de {@code Cache-Control} comme {@code ResponseHeaderBag} : directives triées par ordre
 * alphabétique, séparées par {@code ", "} (A-ATT-13 point 5). Squelette de T1.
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
    throw new UnsupportedOperationException("T1 : SymfonyCacheControl.render");
  }
}
