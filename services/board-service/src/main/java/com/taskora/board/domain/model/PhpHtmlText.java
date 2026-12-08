package com.taskora.board.domain.model;

/**
 * {@code strip_tags} et {@code html_entity_decode} de PHP 8.4 (drapeaux par défaut {@code
 * ENT_QUOTES | ENT_SUBSTITUTE | ENT_HTML401} : table HTML 4.01, {@code &apos;} non décodé, entité
 * numérique refusée par {@code unicode_cp_is_allowed} laissée telle quelle). Fonctions pures,
 * prouvées par l'oracle {@code php-oracle/t4-comments.json}.
 */
public final class PhpHtmlText {
  private PhpHtmlText() {}

  /**
   * {@code strip_tags($s)} sans balise permise.
   *
   * @param s texte
   * @return texte sans balise, commentaire ni instruction
   */
  public static String stripTags(String s) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code html_entity_decode($s)} avec les drapeaux par défaut de PHP 8.4, en UTF-8.
   *
   * @param s texte
   * @return texte décodé
   */
  public static String htmlEntityDecode(String s) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
