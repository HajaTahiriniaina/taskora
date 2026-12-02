package com.taskora.board.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * Comparaison d'arbres HTML (B-ADR-7 point 4) : jsoup analyse les deux textes comme un fragment de
 * {@code <body>} ; l'arbre est écrit sous une forme canonique où seuls disparaissent les écarts
 * tolérés (guillemets, ordre des attributs, forme des entités, éléments vides auto-fermants, casse
 * des noms). Tout élément, attribut, valeur d'attribut décodée ou nœud texte en plus ou en moins
 * fait échouer la comparaison.
 */
public final class LotBHtmlTrees {
  private LotBHtmlTrees() {}

  /** Forme canonique de l'arbre. */
  public static String canonical(String html) {
    Document doc = Jsoup.parseBodyFragment(html);
    StringBuilder sb = new StringBuilder();
    for (Node child : doc.body().childNodes()) {
      write(sb, child);
    }
    return sb.toString();
  }

  /** Premier écart entre deux formes canoniques, ou {@code null} si identiques. */
  public static String firstDifference(String expectedHtml, String actualHtml) {
    String e = canonical(expectedHtml);
    String a = canonical(actualHtml);
    if (e.equals(a)) {
      return null;
    }
    int i = 0;
    int max = Math.min(e.length(), a.length());
    while (i < max && e.charAt(i) == a.charAt(i)) {
      i++;
    }
    return "arbres différents à la position "
        + i
        + " (longueurs attendue "
        + e.length()
        + ", obtenue "
        + a.length()
        + ")\n  attendu : …"
        + excerpt(e, i)
        + "…\n  obtenu  : …"
        + excerpt(a, i)
        + "…";
  }

  private static String excerpt(String s, int at) {
    int from = Math.max(0, at - 80);
    int to = Math.min(s.length(), at + 120);
    return s.substring(from, to);
  }

  /** Éléments rencontrés (noms en minuscules), dans l'ordre du document. */
  public static List<Element> elements(String html) {
    Document doc = Jsoup.parseBodyFragment(html);
    return new ArrayList<>(
        doc.body().getAllElements().subList(1, doc.body().getAllElements().size()));
  }

  private static void write(StringBuilder sb, Node node) {
    switch (node) {
      case TextNode t -> sb.append('"').append(escape(t.getWholeText())).append('"');
      case Comment c -> sb.append("<!--").append(escape(c.getData())).append("-->");
      case Element el -> {
        sb.append('<').append(el.normalName());
        Map<String, String> attributes = new TreeMap<>();
        for (Attribute a : el.attributes()) {
          attributes.put(a.getKey().toLowerCase(Locale.ROOT), a.getValue());
        }
        attributes.forEach(
            (k, v) -> sb.append(' ').append(k).append("=\"").append(escape(v)).append('"'));
        sb.append('>');
        for (Node child : el.childNodes()) {
          write(sb, child);
        }
        sb.append("</").append(el.normalName()).append('>');
      }
      case null, default -> {}
    }
  }

  private static String escape(String s) {
    StringBuilder out = new StringBuilder(s.length() + 8);
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20 || c == 0xA0 || c == 0x200B || c == 0xFEFF || c == 0xFFFD) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    return out.toString();
  }
}
