package com.taskora.imports.domain.trello;

import java.util.regex.Pattern;

/** {@code TrelloFileTransfer::isTrelloFileUrl} (IF12), ancrage {@code $} de PCRE. */
public final class TrelloFileUrl {
  private static final Pattern FILE_URL =
      Pattern.compile(
          "https://(?:api\\.)?trello\\.com/1/cards/[a-f0-9]{24}/attachments/[a-f0-9]{24}"
              + "/download/[^ \\t\\n\\x0B\\f\\r]+\\n?");

  private TrelloFileUrl() {}

  /**
   * Indique si l'URL est celle d'un fichier déposé sur Trello.
   *
   * @param url URL
   * @return vrai si elle correspond au motif {@code FILE_URL}
   */
  public static boolean isTrelloFileUrl(String url) {
    return FILE_URL.matcher(url).matches();
  }
}
