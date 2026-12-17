package com.taskora.imports.domain.trello;

import java.util.List;
import java.util.Map;

/** {@code TrelloImporter::historyEntries} (IF13). */
public final class TrelloHistoryMapper {
  private TrelloHistoryMapper() {}

  /**
   * Entrée d'historique : type d'activité et charge.
   *
   * @param type type
   * @param data charge (valeurs brutes de l'export, comme PHP)
   */
  public record Entry(String type, Map<String, Object> data) {}

  /**
   * Zéro entrée ou plus pour une action Trello.
   *
   * @param action action (Map/List/String/Number/Boolean/null, I-ADR-1 point 5)
   * @param memberNames noms des membres par identifiant
   * @return entrées dans l'ordre de PHP
   */
  public static List<Entry> historyEntries(Map<String, Object> action, Map<String, String> memberNames) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
