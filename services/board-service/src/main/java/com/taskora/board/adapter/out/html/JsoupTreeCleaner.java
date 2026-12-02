package com.taskora.board.adapter.out.html;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeFilter;
import org.jsoup.select.NodeTraversor;

/**
 * Première étape du nettoyage (B-ADR-7 point 6) : analyse HTML5 par jsoup (arbre normalisé,
 * fermetures implicites, NUL → U+FFFD), puis, sur l'arbre : commentaires et éléments non autorisés
 * retirés <b>avec leur contenu</b>, attributs filtrés selon {@code app.rich_text}, URL normalisées
 * ({@link UrlRules}), styles débarrassés de leurs déclarations dangereuses ({@link StyleRules}),
 * {@code rel} et {@code target} forcés sur les liens. Le fragment est resérialisé ; il passe
 * ensuite par la politique OWASP, qui le remplace par sa propre sortie si elle y trouve la moindre
 * chose à retirer.
 */
final class JsoupTreeCleaner {
  /** Éléments autorisés et leurs attributs ({@code app.rich_text}). */
  private static final Map<String, Set<String>> ALLOWED =
      Map.ofEntries(
          Map.entry("p", Set.of("style")),
          Map.entry("br", Set.of()),
          Map.entry("strong", Set.of()),
          Map.entry("b", Set.of()),
          Map.entry("em", Set.of()),
          Map.entry("i", Set.of()),
          Map.entry("u", Set.of()),
          Map.entry("s", Set.of()),
          Map.entry("code", Set.of()),
          Map.entry("pre", Set.of()),
          Map.entry("blockquote", Set.of()),
          Map.entry("h1", Set.of("style")),
          Map.entry("h2", Set.of("style")),
          Map.entry("h3", Set.of("style")),
          Map.entry("hr", Set.of()),
          Map.entry("ul", Set.of("data-type")),
          Map.entry("ol", Set.of("start", "data-type")),
          Map.entry("li", Set.of("data-type", "data-checked")),
          Map.entry("label", Set.of()),
          Map.entry("input", Set.of("type", "checked", "disabled")),
          Map.entry("div", Set.of()),
          Map.entry("span", Set.of("style", "data-type", "data-id", "data-label")),
          Map.entry("mark", Set.of("style", "data-color")),
          Map.entry("a", Set.of("href", "title", "target", "rel")),
          Map.entry("img", Set.of("src", "alt", "title", "width", "height")));

  /** Attribut vide écrit {@code nom=""} : Symfony l'écrit sans valeur. */
  private static final Pattern EMPTY_ATTRIBUTE =
      Pattern.compile("(<[^<>]*?\\s[a-z-]+)=\"\"(?=[\\s/>])");

  private JsoupTreeCleaner() {}

  /**
   * Nettoie un fragment HTML.
   *
   * @param html fragment (déjà tronqué)
   * @return fragment HTML ne contenant que des éléments et attributs autorisés
   */
  static String clean(String html) {
    String source = TagAtEnd.closeUnquotedValue(html.replace('\u0000', '�'));
    Document document = Jsoup.parseBodyFragment(source);
    Element body = document.body();
    NodeTraversor.filter(new Cleaning(body), body);
    return HtmlWriter.children(body);
  }

  /**
   * Écrit les attributs vides sans valeur ({@code <p style>}, {@code <img alt>}), comme la
   * sérialisation de Symfony, dans le HTML d'un autre rédacteur (OWASP). Un attribut ne contient
   * jamais de guillemet brut : les valeurs sont échappées, et le texte ne contient ni {@code <} ni
   * {@code >} bruts.
   *
   * @param html fragment sérialisé
   * @return fragment dont les attributs vides n'ont pas de valeur
   */
  static String withoutEmptyValues(String html) {
    String previous;
    String current = html;
    do {
      previous = current;
      current = EMPTY_ATTRIBUTE.matcher(previous).replaceAll("$1");
    } while (!current.equals(previous));
    return current;
  }

  /** Retire ce qui n'est pas autorisé ; la racine ({@code body}) n'est jamais touchée. */
  private static final class Cleaning implements NodeFilter {
    private final Element root;

    Cleaning(Element root) {
      this.root = root;
    }

    @Override
    public FilterResult head(Node node, int depth) {
      if (node == root || node instanceof TextNode) {
        return FilterResult.CONTINUE;
      }
      if (!(node instanceof Element element)) {
        // commentaires, déclarations, instructions de traitement, données de script
        return FilterResult.REMOVE;
      }
      Set<String> attributes = ALLOWED.get(element.normalName());
      if (attributes == null) {
        return FilterResult.REMOVE;
      }
      filterAttributes(element, attributes);
      return FilterResult.CONTINUE;
    }

    @Override
    public FilterResult tail(Node node, int depth) {
      return FilterResult.CONTINUE;
    }
  }

  private static void filterAttributes(Element element, Set<String> allowed) {
    String tag = element.normalName();
    List<String> remove = new ArrayList<>();
    Map<String, String> replace = new LinkedHashMap<>();
    for (Attribute attribute : element.attributes()) {
      String name = attribute.getKey();
      if (!allowed.contains(name)) {
        remove.add(name);
        continue;
      }
      String value = attribute.getValue();
      @Nullable String normalized = value;
      if ("a".equals(tag) && "href".equals(name)) {
        normalized = UrlRules.normalize(value, UrlRules.LINK_SCHEMES);
      } else if ("img".equals(tag) && "src".equals(name)) {
        normalized = UrlRules.normalize(value, UrlRules.MEDIA_SCHEMES);
      } else if ("style".equals(name)) {
        normalized = StyleRules.withoutDangerousDeclarations(value);
      }
      if (normalized == null) {
        remove.add(name);
      } else if (!normalized.equals(value)) {
        replace.put(name, normalized);
      }
    }
    remove.forEach(element::removeAttr);
    replace.forEach(element::attr);
    if ("a".equals(tag)) {
      element.attr("rel", "noopener noreferrer");
      element.attr("target", "_blank");
    }
  }
}
