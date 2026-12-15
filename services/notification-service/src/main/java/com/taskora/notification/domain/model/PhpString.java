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
    int start = 0;
    int end = value.length();
    while (start < end && isTrimmed(value.charAt(start))) {
      start++;
    }
    while (end > start && isTrimmed(value.charAt(end - 1))) {
      end--;
    }
    return value.substring(start, end);
  }

  /**
   * {@code mb_substr($s, 0, $length)} : points de code.
   *
   * @param value chaîne
   * @param length nombre maximal de points de code
   * @return préfixe
   */
  public static String prefix(String value, int length) {
    if (value.codePointCount(0, value.length()) <= length) {
      return value;
    }
    return value.substring(0, value.offsetByCodePoints(0, length));
  }

  private static boolean isTrimmed(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == 0 || c == 0x0B;
  }
}
