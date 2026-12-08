package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.HtmlLink;
import java.util.List;

/** Analyse HTML5 d'un contenu stocké (jsoup, confiné à {@code adapter.out.html}). */
public interface CommentHtmlPort {

  /**
   * Éléments {@code a[href]} et {@code img[src]} de {@code <!doctype html><html><body>} + contenu +
   * {@code </body></html>}, dans l'ordre du document, hors contenu de {@code <template>}.
   *
   * @param storedContent contenu stocké (HTML ou texte non HTML)
   * @return éléments
   */
  List<HtmlLink> links(String storedContent);
}
