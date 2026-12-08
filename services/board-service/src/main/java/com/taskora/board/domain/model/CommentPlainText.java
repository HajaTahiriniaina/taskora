package com.taskora.board.domain.model;

/**
 * Texte brut d'un commentaire ({@code CardController::comment}, ligne 237) : {@code
 * trim(html_entity_decode(strip_tags(str_replace(['</p>','<br>'], ' ', $content))))}, appliqué
 * littéralement au contenu <b>stocké</b> (B-ADR-16 point 2).
 */
public final class CommentPlainText {
  private CommentPlainText() {}

  /**
   * Calcule le texte brut.
   *
   * @param storedContent contenu stocké (HTML nettoyé, ou texte non HTML tel quel)
   * @return texte brut
   */
  public static String of(String storedContent) {
    String spaced = storedContent.replace("</p>", " ").replace("<br>", " ");
    return PhpString.trim(PhpHtmlText.htmlEntityDecode(PhpHtmlText.stripTags(spaced)));
  }
}
