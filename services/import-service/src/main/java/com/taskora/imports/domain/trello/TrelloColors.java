package com.taskora.imports.domain.trello;

import java.util.Map;

/** {@code COLORS} et {@code BACKGROUNDS} de {@code TrelloImporter} (IF10). */
public final class TrelloColors {
  private TrelloColors() {}

  /**
   * Table des 30 couleurs Trello vers hexadécimal.
   *
   * @return table
   */
  public static Map<String, String> colors() {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  /**
   * Table {@code prefs.background} vers fond Taskora.
   *
   * @return table
   */
  public static Map<String, String> backgrounds() {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
