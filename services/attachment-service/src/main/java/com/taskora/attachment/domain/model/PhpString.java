package com.taskora.attachment.domain.model;

/**
 * Fonctions de chaîne de PHP reproduites (implémentation propre à attachment-service, pas une copie
 * de board).
 */
public final class PhpString {
  /** Caractères retirés par {@code trim} sans second argument. */
  private static final String TRIMMED = " \t\n\r\0\u000B";

  private PhpString() {}

  /**
   * {@code trim} de PHP : espace, \t, \n, \r, \0, \x0B aux deux extrémités.
   *
   * @param s chaîne
   * @return chaîne rognée
   */
  public static String trim(String s) {
    return trim(s, TRIMMED);
  }

  /**
   * {@code trim($s, $characters)} de PHP, liste de caractères sans plage.
   *
   * @param s chaîne
   * @param characters caractères à retirer aux deux extrémités
   * @return chaîne rognée
   */
  public static String trim(String s, String characters) {
    return rtrim(ltrim(s, characters), characters);
  }

  /**
   * {@code ltrim($s, $characters)} de PHP, liste de caractères sans plage.
   *
   * @param s chaîne
   * @param characters caractères à retirer au début
   * @return chaîne rognée
   */
  public static String ltrim(String s, String characters) {
    int start = 0;
    while (start < s.length() && characters.indexOf(s.charAt(start)) >= 0) {
      start++;
    }
    return s.substring(start);
  }

  /**
   * {@code rtrim($s, $characters)} de PHP, liste de caractères sans plage.
   *
   * @param s chaîne
   * @param characters caractères à retirer à la fin
   * @return chaîne rognée
   */
  public static String rtrim(String s, String characters) {
    int end = s.length();
    while (end > 0 && characters.indexOf(s.charAt(end - 1)) >= 0) {
      end--;
    }
    return s.substring(0, end);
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
    int count = s.codePointCount(0, s.length());
    if (start >= count) {
      return "";
    }
    int from = s.offsetByCodePoints(0, start);
    int to = s.offsetByCodePoints(from, Math.min(length, count - start));
    return s.substring(from, to);
  }

  /**
   * {@code strtolower} de PHP 8.2+ : lettres ASCII seulement, indépendamment de la locale.
   *
   * @param s chaîne
   * @return chaîne en minuscules ASCII
   */
  public static String asciiLower(String s) {
    StringBuilder out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      out.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
    }
    return out.toString();
  }

  /**
   * Valeur « fausse » de PHP pour une chaîne : vide ou {@code "0"}.
   *
   * @param s chaîne
   * @return vrai si PHP la tient pour fausse
   */
  public static boolean falsy(String s) {
    return s.isEmpty() || "0".equals(s);
  }

  /**
   * {@code preg_replace('/[^A-Za-z0-9]/', '', $s)} : ne garde que les lettres et chiffres ASCII.
   *
   * @param s chaîne
   * @return lettres et chiffres ASCII de la chaîne
   */
  public static String asciiAlnumOnly(String s) {
    StringBuilder out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
        out.append(c);
      }
    }
    return out.toString();
  }
}
