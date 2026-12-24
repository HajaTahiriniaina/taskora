package com.taskora.gateway.compat;

/**
 * Seule entrée des cibles des tests compat de la gateway. Ces tests ÉCRIVENT, commutent nginx et
 * arrêtent des conteneurs : aucune valeur par défaut, un accord explicite {@code
 * -Dcompat.disposable.stack=true}, et jamais le projet de production.
 */
final class CompatTarget {
  static final String CONSENT = "compat.disposable.stack";
  private static final String PRODUCTION = "taskora";

  private CompatTarget() {}

  /** Valeur de la propriété système, ou échec : absente, vide, ou accord non donné. */
  static String require(String property) {
    String value = System.getProperty(property);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(
          "Test compat refusé : -D" + property + " est obligatoire (aucune valeur par défaut).");
    }
    if (!"true".equals(System.getProperty(CONSENT))) {
      throw new IllegalStateException(
          "Test compat refusé : -D"
              + CONSENT
              + "=true est obligatoire, pour une pile jetable seulement.");
    }
    return value.trim();
  }

  /** Nom d'un projet compose jetable. */
  static String composeProject(String property) {
    String project = require(property);
    if (PRODUCTION.equals(project)) {
      throw new IllegalStateException(
          "Test compat refusé : le projet compose « " + PRODUCTION + " » n'est pas jetable.");
    }
    return project;
  }
}
