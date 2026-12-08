package com.taskora.board.domain.model;

/**
 * Comparaison sans casse de {@code mb_stripos} (mbstring de PHP 8.4 : repli de casse simple
 * d'Unicode, point de code par point de code, 1 pour 1 ; H2-T4).
 */
public final class PhpCaseFold {
  private static final int ASCII_LIMIT = 0x80;
  private static final int DOTTED_CAPITAL_I = 0x130;
  private static final int DOTLESS_SMALL_I = 0x131;
  private static final int CHEROKEE_UPPER_START = 0x13A0;
  private static final int CHEROKEE_UPPER_END = 0x13F5;
  private static final int CHEROKEE_SMALL_EXTRA_START = 0x13F8;
  private static final int CHEROKEE_SMALL_EXTRA_END = 0x13FD;
  private static final int CHEROKEE_EXTRA_SHIFT = 8;
  private static final int CHEROKEE_SMALL_START = 0xAB70;
  private static final int CHEROKEE_SMALL_END = 0xABBF;

  private PhpCaseFold() {}

  /**
   * Repli de casse simple de chaque point de code.
   *
   * @param s texte
   * @return texte replié (même nombre de points de code)
   */
  public static String fold(String s) {
    StringBuilder out = new StringBuilder(s.length());
    s.codePoints().forEach(cp -> out.appendCodePoint(fold(cp)));
    return out.toString();
  }

  /**
   * Repli de casse simple d'un point de code ({@code CaseFolding.txt}, statuts C et S) : minuscule
   * de la majuscule, sauf là où le repli d'Unicode n'est pas cette minuscule : I pointé et i sans
   * point inchangés (statut T seulement, que mbstring ignore), cherokee replié vers ses majuscules.
   */
  private static int fold(int codePoint) {
    if (codePoint < ASCII_LIMIT) {
      return codePoint >= 'A' && codePoint <= 'Z' ? codePoint + ('a' - 'A') : codePoint;
    }
    if (codePoint == DOTTED_CAPITAL_I || codePoint == DOTLESS_SMALL_I) {
      return codePoint;
    }
    if (codePoint >= CHEROKEE_UPPER_START && codePoint <= CHEROKEE_UPPER_END) {
      return codePoint;
    }
    if (codePoint >= CHEROKEE_SMALL_EXTRA_START && codePoint <= CHEROKEE_SMALL_EXTRA_END) {
      return codePoint - CHEROKEE_EXTRA_SHIFT;
    }
    if (codePoint >= CHEROKEE_SMALL_START && codePoint <= CHEROKEE_SMALL_END) {
      return Character.toUpperCase(codePoint);
    }
    return Character.toLowerCase(Character.toUpperCase(codePoint));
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
    if (needle.isEmpty()) {
      return !haystack.isEmpty();
    }
    return fold(haystack).contains(fold(needle));
  }
}
