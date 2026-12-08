package com.taskora.attachment.domain.model;

/** Fonctions de chaîne de PHP reproduites (A-ATT-5 : copie, pas de module partagé). */
public final class PhpString {
  private PhpString() {}

  /**
   * {@code trim} de PHP : espace, \t, \n, \r, \0, \x0B aux deux extrémités.
   *
   * @param s chaîne
   * @return chaîne rognée
   */
  public static String trim(String s) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code mb_substr($s, $start, $length)} en points de code ({@code start} et {@code length}
   * positifs).
   *
   * @param s chaîne
   * @param start premier point de code
   * @param length nombre de points de code au plus
   * @return sous-chaîne
   */
  public static String mbSubstr(String s, int start, int length) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
