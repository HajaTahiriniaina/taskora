package com.taskora.board.adapter.out.html;

import com.taskora.board.application.port.out.CommentHtmlPort;
import com.taskora.board.domain.model.HtmlLink;
import java.util.ArrayList;
import java.util.List;
import org.jsoup.Jsoup;
import org.jsoup.nodes.DataNode;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeFilter;

/**
 * Analyse HTML5 (jsoup) du contenu stocké d'un commentaire, comme {@code
 * Dom\HTMLDocument::createFromString} puis {@code querySelectorAll('a[href], img[src]')} de {@code
 * CommentAttachments::collect}.
 *
 * <p>Le contenu d'un {@code <template>} n'appartient pas au document chez PHP (fragment séparé) :
 * il n'est ni parcouru, ni compté dans le {@code textContent} d'un lien. Les fins de ligne sont
 * normalisées avant l'analyse comme le prétraitement du flux HTML5 ({@code CR LF} et {@code CR} →
 * {@code LF}).
 */
public class JsoupCommentHtml implements CommentHtmlPort {
  private static final String TEMPLATE = "template";

  @Override
  public List<HtmlLink> links(String storedContent) {
    String normalized = storedContent.replace("\r\n", "\n").replace('\r', '\n');
    Document doc = Jsoup.parse("<!doctype html><html><body>" + normalized + "</body></html>", "");
    List<HtmlLink> out = new ArrayList<>();
    doc.filter(
        new NodeFilter() {
          @Override
          public FilterResult head(Node node, int depth) {
            if (!(node instanceof Element e)) {
              return FilterResult.CONTINUE;
            }
            String tag = e.normalName();
            if (TEMPLATE.equals(tag)) {
              return FilterResult.SKIP_ENTIRELY;
            }
            if ("a".equals(tag) && e.hasAttr("href")) {
              out.add(new HtmlLink(false, e.attr("href"), textContent(e)));
            } else if ("img".equals(tag) && e.hasAttr("src")) {
              out.add(new HtmlLink(true, e.attr("src"), e.attr("alt")));
            }
            return FilterResult.CONTINUE;
          }

          @Override
          public FilterResult tail(Node node, int depth) {
            return FilterResult.CONTINUE;
          }
        });
    return out;
  }

  /** {@code textContent} du DOM : nœuds texte descendants, hors {@code <template>}. */
  private static String textContent(Element element) {
    StringBuilder text = new StringBuilder();
    element.filter(
        new NodeFilter() {
          @Override
          public FilterResult head(Node node, int depth) {
            if (node instanceof Element e && TEMPLATE.equals(e.normalName())) {
              return FilterResult.SKIP_ENTIRELY;
            }
            if (node instanceof TextNode t) {
              text.append(t.getWholeText());
            } else if (node instanceof DataNode d) {
              text.append(d.getWholeData());
            }
            return FilterResult.CONTINUE;
          }

          @Override
          public FilterResult tail(Node node, int depth) {
            return FilterResult.CONTINUE;
          }
        });
    return text.toString();
  }
}
