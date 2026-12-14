package com.taskora.notification.domain.model;

/** Fonctions de chaîne de PHP utilisées par les règles d'entrée. */
public final class PhpString {

  private PhpString() {}

  /**
   * {@code trim($s)} : espace, tabulation, saut de ligne, retour chariot, NUL, tabulation
   * verticale.
   *
   * @param value chaîne
   * @return chaîne rognée
   */
  public static String trim(String value) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code mb_substr($s, 0, $length)} : points de code.
   *
   * @param value chaîne
   * @param length nombre maximal de points de code
   * @return préfixe
   */
  public static String prefix(String value, int length) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
