package com.taskora.attachment.domain.model;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code TrelloFileTransfer::rewriteLinks} : les liens vers un fichier Trello visent la copie. */
public final class TrelloFileLinks {
  private TrelloFileLinks() {}

  /**
   * Réécrit les liens d'un texte.
   *
   * @param text description ou commentaire
   * @param trelloId identifiant Trello de la pièce jointe, hexadécimal
   * @param newUrl adresse de la copie
   * @return texte réécrit
   */
  public static String rewrite(String text, String trelloId, String newUrl) {
    Pattern link =
        Pattern.compile(
            "https?://(?:api\\.)?trello\\.com/1/cards/[a-f0-9]{24}/attachments/"
                + Pattern.quote(trelloId)
                + "/(?:download|previews)/[^\\s)\\]\"'<>]*");
    return link.matcher(text).replaceAll(Matcher.quoteReplacement(newUrl));
  }
}
