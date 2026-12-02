package com.taskora.board.adapter.out.html;

/**
 * Balise ouvrante coupée par la fin du texte (troncature à 200 000 octets, entrée tronquée). Le
 * moteur HTML de Symfony (PHP 8.4, lexbor) émet la balise quand la fin du texte tombe dans la
 * valeur non guillemetée d'un attribut ({@code <img src=x onerror=alert(1)//}), alors que la
 * spécification HTML5, suivie par jsoup, l'abandonne. La balise est donc fermée ici ; dans tous les
 * autres états (nom de balise, nom d'attribut, valeur guillemetée…) la balise reste abandonnée,
 * comme dans le corpus partagé (<code>big-06</code> : {@code <p} final).
 */
final class TagAtEnd {
  private TagAtEnd() {}

  /**
   * Ferme une balise ouvrante interrompue dans une valeur d'attribut non guillemetée.
   *
   * @param html texte
   * @return texte, suivi de {@code >} si nécessaire
   */
  static String closeUnquotedValue(String html) {
    int start = html.lastIndexOf('<');
    if (start < 0 || start + 1 >= html.length() || !isAsciiLetter(html.charAt(start + 1))) {
      return html;
    }
    if (html.indexOf('>', start) >= 0) {
      return html;
    }
    int length = html.length();
    int i = start + 1;
    while (i < length && !isSpace(html.charAt(i)) && html.charAt(i) != '/') {
      i++;
    }
    while (true) {
      // avant le nom d'un attribut
      while (i < length && (isSpace(html.charAt(i)) || html.charAt(i) == '/')) {
        i++;
      }
      if (i >= length) {
        return html;
      }
      // nom d'attribut
      i++;
      while (i < length
          && !isSpace(html.charAt(i))
          && html.charAt(i) != '/'
          && html.charAt(i) != '=') {
        i++;
      }
      while (i < length && isSpace(html.charAt(i))) {
        i++;
      }
      if (i >= length) {
        return html;
      }
      if (html.charAt(i) != '=') {
        continue;
      }
      i++;
      while (i < length && isSpace(html.charAt(i))) {
        i++;
      }
      if (i >= length) {
        return html;
      }
      char quote = html.charAt(i);
      if (quote == '"' || quote == '\'') {
        int close = html.indexOf(quote, i + 1);
        if (close < 0) {
          return html;
        }
        i = close + 1;
        continue;
      }
      // valeur non guillemetée : jusqu'à un blanc
      while (i < length && !isSpace(html.charAt(i))) {
        i++;
      }
      if (i >= length) {
        return html + ">";
      }
    }
  }

  private static boolean isAsciiLetter(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  private static boolean isSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
  }
}
