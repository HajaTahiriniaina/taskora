package com.taskora.board.adapter.out.html;

import com.taskora.board.application.port.out.RichTextSanitizerPort;
import java.nio.charset.StandardCharsets;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.owasp.html.AttributePolicy;
import org.owasp.html.HtmlChangeListener;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;

/**
 * Nettoyeur HTML de politique {@code app.rich_text} (B-ADR-7 et sa révision du point 6 ; seul
 * paquet, avec jsoup, à importer {@code org.jsoup} et {@code org.owasp.html}). Équivalent de {@code
 * HtmlSanitizer::sanitize} de Symfony :
 *
 * <ol>
 *   <li>troncature à 200 000 <b>octets</b> UTF-8, à une frontière de caractère ({@code
 *       max_input_length}), sans erreur ;
 *   <li>analyse HTML5 et nettoyage de l'arbre par jsoup ({@link JsoupTreeCleaner}) : éléments non
 *       autorisés supprimés avec leur contenu, attributs, URL et styles filtrés, {@code rel} et
 *       {@code target} forcés sur {@code <a>} ;
 *   <li>politique OWASP construite à partir de {@code app.rich_text} (filet de sécurité) : jamais
 *       d'élément ni d'attribut hors liste, de schéma hors {@code http}, {@code https}, {@code
 *       mailto}, de gestionnaire {@code on*}, de {@code javascript:} ni de {@code url(}. Si OWASP
 *       retire quoi que ce soit au fragment de jsoup (ce qui ne doit jamais arriver, puisque jsoup
 *       a déjà tout retiré), la sortie d'OWASP remplace celle de jsoup. Sinon, le fragment de jsoup
 *       est rendu tel quel : OWASP réécrit des valeurs que Symfony garde intactes (parenthèses des
 *       URL en {@code %28}, attributs booléens vides en {@code checked="checked"}).
 * </ol>
 *
 * <p>Le traitement complet ({@code trim}, styles, {@code null}) est celui de {@code
 * com.taskora.board.domain.model.RichText}. La politique est construite une fois ; l'instance est
 * immuable et sûre entre threads.
 */
public final class OwaspRichTextSanitizer implements RichTextSanitizerPort {
  /** {@code max_input_length} de {@code app.rich_text}, en octets. */
  static final int MAX_INPUT_BYTES = 200_000;

  private final PolicyFactory policy = buildPolicy();

  /** Crée le nettoyeur (la politique est construite une fois, immuable, sûre entre threads). */
  public OwaspRichTextSanitizer() {
    // la politique est construite à l'initialisation du champ
  }

  @Override
  public String sanitize(String html) {
    String cleaned = JsoupTreeCleaner.clean(truncate(html));
    Discards discards = new Discards();
    String enforced = policy.sanitize(cleaned, discards, discards);
    return discards.any ? JsoupTreeCleaner.withoutEmptyValues(enforced) : cleaned;
  }

  /** {@code mb_strcut($html, 0, 200000)} : coupe à une frontière de caractère UTF-8. */
  static String truncate(String html) {
    // Au plus trois octets UTF-8 par unité UTF-16 : en dessous de 66 667 unités, rien à couper.
    if (html.length() <= MAX_INPUT_BYTES / 3) {
      return html;
    }
    byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
    if (bytes.length <= MAX_INPUT_BYTES) {
      return html;
    }
    int end = MAX_INPUT_BYTES;
    // Recule tant que l'octet suivant la coupure est un octet de continuation (10xxxxxx).
    while (end > 0 && (bytes[end] & 0xC0) == 0x80) {
      end--;
    }
    return new String(bytes, 0, end, StandardCharsets.UTF_8);
  }

  private static PolicyFactory buildPolicy() {
    AttributePolicy style = (element, attribute, value) -> allowedStyle(value);
    return new HtmlPolicyBuilder()
        .allowElements(
            "p",
            "br",
            "strong",
            "b",
            "em",
            "i",
            "u",
            "s",
            "code",
            "pre",
            "blockquote",
            "h1",
            "h2",
            "h3",
            "hr",
            "ul",
            "ol",
            "li",
            "label",
            "input",
            "div",
            "span",
            "mark",
            "a",
            "img")
        .allowWithoutAttributes("a", "img", "input", "span")
        .allowAttributes("style")
        .matching(style)
        .onElements("p", "h1", "h2", "h3", "span", "mark")
        .allowAttributes("data-type")
        .onElements("ul", "ol", "li", "span")
        .allowAttributes("start")
        .onElements("ol")
        .allowAttributes("data-checked")
        .onElements("li")
        .allowAttributes("type", "checked", "disabled")
        .onElements("input")
        .allowAttributes("data-id", "data-label")
        .onElements("span")
        .allowAttributes("data-color")
        .onElements("mark")
        .allowAttributes("href", "title")
        .onElements("a")
        .allowAttributes("target")
        .matching(false, "_blank")
        .onElements("a")
        .allowAttributes("rel")
        .matching(false, "noopener noreferrer")
        .onElements("a")
        .allowAttributes("src", "alt", "title", "width", "height")
        .onElements("img")
        .allowUrlProtocols("http", "https", "mailto")
        .toFactory();
  }

  @SuppressWarnings("nullness") // l'interface d'OWASP n'est pas annotée : null = attribut refusé
  private static @Nullable String allowedStyle(String value) {
    return StyleRules.isDangerous(value) ? null : value;
  }

  /** Enregistre que la politique OWASP a retiré un élément ou un attribut. */
  private static final class Discards implements HtmlChangeListener<Object> {
    private boolean any;

    @Override
    public void discardedTag(@Nullable Object context, String elementName) {
      any = true;
    }

    @Override
    public void discardedAttributes(
        @Nullable Object context, String tagName, String... attributeNames) {
      any = true;
    }
  }
}
