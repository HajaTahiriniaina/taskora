package com.taskora.notification.compat;

/** Normalisation d'en-têtes des tests de compatibilité, sans expression régulière. */
final class HeaderNormalizer {

  private HeaderNormalizer() {}

  /**
   * Supprime les espaces et tabulations situés immédiatement avant et après chaque {@code ;}. Le
   * reste de la chaîne est conservé. Temps linéaire.
   */
  static String compactSemicolons(String value) {
    int n = value.length();
    StringBuilder out = new StringBuilder(n);
    int i = 0;
    while (i < n) {
      char c = value.charAt(i);
      if (c == ' ' || c == '\t') {
        int j = i;
        while (j < n && (value.charAt(j) == ' ' || value.charAt(j) == '\t')) {
          j++;
        }
        if (j < n && value.charAt(j) == ';') {
          i = j; // blancs avant ';' supprimés
        } else {
          out.append(value, i, j);
          i = j;
        }
      } else if (c == ';') {
        out.append(';');
        i++;
        while (i < n && (value.charAt(i) == ' ' || value.charAt(i) == '\t')) {
          i++; // blancs après ';' supprimés
        }
      } else {
        out.append(c);
        i++;
      }
    }
    return out.toString();
  }
}
