package com.taskora.board.adapter.out.html;

import java.util.Set;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * Sérialise un arbre déjà nettoyé (seuls des éléments autorisés, des textes et des attributs
 * filtrés) comme le fait Symfony : texte et valeurs échappés ({@code & < >} et {@code "}, donc
 * jamais de guillemet brut hors des délimiteurs d'attribut), éléments vides auto-fermants, attribut
 * vide écrit sans valeur, aucun caractère perdu. jsoup n'est pas utilisé pour écrire : en mode XML
 * il retire les caractères de contrôle, en mode HTML il réduit {@code checked="checked"} en {@code
 * checked}.
 */
final class HtmlWriter {
  private static final Set<String> VOID_ELEMENTS = Set.of("br", "hr", "img", "input");
  private static final char REPLACEMENT = '�';

  private HtmlWriter() {}

  /**
   * Écrit les enfants d'un élément.
   *
   * @param parent élément dont on écrit le contenu
   * @return fragment HTML
   */
  static String children(Element parent) {
    StringBuilder out = new StringBuilder();
    for (Node child : parent.childNodes()) {
      write(child, out);
    }
    return out.toString();
  }

  private static void write(Node node, StringBuilder out) {
    if (node instanceof TextNode text) {
      escape(text.getWholeText(), out);
    } else if (node instanceof Element element) {
      writeElement(element, out);
    }
  }

  private static void writeElement(Element element, StringBuilder out) {
    String name = element.normalName();
    out.append('<').append(name);
    for (Attribute attribute : element.attributes()) {
      out.append(' ').append(attribute.getKey());
      String value = attribute.getValue();
      if (!value.isEmpty()) {
        out.append("=\"");
        escape(value, out);
        out.append('"');
      }
    }
    if (VOID_ELEMENTS.contains(name)) {
      out.append(" />");
      return;
    }
    out.append('>');
    if ("pre".equals(name) && startsWithNewline(element)) {
      // L'analyseur HTML ignore un saut de ligne juste après <pre> : on le double pour le garder.
      out.append('\n');
    }
    for (Node child : element.childNodes()) {
      write(child, out);
    }
    out.append("</").append(name).append('>');
  }

  private static boolean startsWithNewline(Element element) {
    return !element.childNodes().isEmpty()
        && element.childNode(0) instanceof TextNode text
        && text.getWholeText().startsWith("\n");
  }

  /**
   * Échappe un texte ou une valeur d'attribut. Une unité de substitution isolée (jsoup décode
   * {@code &#xD800;} tel quel) devient U+FFFD, comme l'analyseur HTML5 de Symfony.
   */
  private static void escape(String value, StringBuilder out) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (Character.isSurrogate(c)) {
        if (Character.isHighSurrogate(c)
            && i + 1 < value.length()
            && Character.isLowSurrogate(value.charAt(i + 1))) {
          out.append(c).append(value.charAt(++i));
        } else {
          out.append(REPLACEMENT);
        }
        continue;
      }
      switch (c) {
        case '&' -> out.append("&amp;");
        case '<' -> out.append("&lt;");
        case '>' -> out.append("&gt;");
        case '"' -> out.append("&quot;");
        default -> out.append(c);
      }
    }
  }
}
