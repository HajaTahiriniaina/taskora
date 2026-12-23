package com.taskora.notification.compat;

import java.util.List;

/**
 * Seule entrée des cibles des tests compat (adresses, base, stockage, projet compose). Ces tests
 * ÉCRIVENT : aucune valeur par défaut, et un accord explicite {@code
 * -Dcompat.disposable.stack=true} attestant que la cible est une pile jetable. Aucune détection par
 * port : la CI utilise les mêmes ports que la pile de travail. Même code dans chaque module (pas de
 * source de test partagée : les images de board et d'identity compilent leurs tests sans elle).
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
              + "=true est obligatoire. Ces tests écrivent : ne le donner que pour une pile"
              + " jetable, jamais pour la pile « taskora ».");
    }
    return value.trim();
  }

  /** Nom d'un projet compose jetable. */
  static String composeProject(String property) {
    String project = require(property);
    refuseProduction(project);
    return project;
  }

  /** Commande {@code docker compose} découpée sur les espaces, qui nomme un projet jetable. */
  static List<String> composeCommand(String property) {
    List<String> words = List.of(require(property).split("\\s+"));
    String project = null;
    for (int i = 0; i < words.size() && project == null; i++) {
      String word = words.get(i);
      if (word.equals("-p") || word.equals("--project-name")) {
        project = i + 1 < words.size() ? words.get(i + 1) : null;
      } else if (word.startsWith("--project-name=")) {
        project = word.substring("--project-name=".length());
      } else if (word.startsWith("-p")) {
        project = word.substring(2);
      }
    }
    if (project == null) {
      throw new IllegalStateException(
          "Test compat refusé : -D" + property + " doit nommer un projet jetable (-p <nom>).");
    }
    refuseProduction(project);
    return words;
  }

  private static void refuseProduction(String project) {
    if (PRODUCTION.equals(project)) {
      throw new IllegalStateException(
          "Test compat refusé : le projet compose « " + PRODUCTION + " » n'est pas jetable.");
    }
  }
}
