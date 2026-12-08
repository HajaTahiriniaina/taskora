package com.taskora.board.adapter.out.html;

import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.domain.model.HtmlLink;
import java.util.List;

/**
 * Analyse HTML5 (jsoup) du contenu stocké d'un commentaire, comme {@code
 * Dom\HTMLDocument::createFromString} puis {@code querySelectorAll('a[href], img[src]')} de {@code
 * CommentAttachments::collect}.
 */
public class JsoupCommentHtml implements CommentHtmlPort {

  @Override
  public List<HtmlLink> links(String storedContent) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
