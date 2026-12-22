package com.taskora.imports.support;

/**
 * Clé et jeton Trello SYNTHÉTIQUES, au bon format ({@code ^[a-f0-9]{32}$} et {@code
 * ^[A-Za-z0-9]{32,256}$}). Constantes fixes : le job {@code import-compat} les recherche dans tous
 * les journaux de la pile et des rapports Surefire/Failsafe (0 occurrence, SC-IMPORT-031). Aucune
 * valeur réelle, aucun appel à Trello.
 */
public final class TrelloTestCredentials {
  public static final String KEY = "5e171e570000cafe5e171e570000f00d";
  public static final String TOKEN = "SyntheticTrelloTokenForTestsOnly0123456789ABCD";

  private TrelloTestCredentials() {}
}
