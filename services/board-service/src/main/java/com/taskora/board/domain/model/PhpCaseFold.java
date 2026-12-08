package com.taskora.board.domain.model;

/**
 * Comparaison sans casse de {@code mb_stripos} (mbstring de PHP 8.4 : repli de casse simple
 * d'Unicode, point de code par point de code, 1 pour 1 ; H2-T4).
 */
public final class PhpCaseFold {
  private PhpCaseFold() {}

  /**
   * Repli de casse simple de chaque point de code.
   *
   * @param s texte
   * @return texte replié (même nombre de points de code)
   */
  public static String fold(String s) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * {@code false !== mb_stripos($haystack, $needle)}.
   *
   * @param haystack texte où chercher
   * @param needle texte cherché (vide : toujours trouvé si {@code haystack} n'est pas vide, comme
   *     PHP 8)
   * @return vrai si trouvé
   */
  public static boolean contains(String haystack, String needle) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
