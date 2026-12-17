package com.taskora.imports.domain.trello;

/** {@code TrelloFileTransfer::isTrelloFileUrl} (IF12), ancrage {@code $} de PCRE. */
public final class TrelloFileUrl {
  private TrelloFileUrl() {}

  /**
   * Indique si l'URL est celle d'un fichier déposé sur Trello.
   *
   * @param url URL
   * @return vrai si elle correspond au motif {@code FILE_URL}
   */
  public static boolean isTrelloFileUrl(String url) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
