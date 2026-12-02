package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.adapter.out.html.OwaspRichTextSanitizer;
import com.taskora.board.support.LotBHtmlTrees;
import com.taskora.board.support.LotBRichTextCorpus;
import com.taskora.board.support.LotBRichTextCorpus.Case;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-CARD-041, SC-CARD-005 (nettoyage) et SC-COMMENT-005 (XSS) : la politique réelle de
 * board-service ({@link OwaspRichTextSanitizer} derrière {@link RichText}) contre le corpus partagé
 * {@code src/test/resources/rich-text-corpus/} dont les sorties attendues viennent du VRAI {@code
 * symfony/html-sanitizer} (voir {@code generate.sh}). Comparaison d'arbres jsoup, jamais d'octets
 * (B-ADR-7 point 4).
 */
class HtmlSanitizerCorpusTest {
  private static final UnaryOperator<String> OWASP = new OwaspRichTextSanitizer();

  private static final Set<String> FORBIDDEN_ELEMENTS =
      Set.of(
          "script",
          "iframe",
          "svg",
          "math",
          "object",
          "embed",
          "style",
          "form",
          "link",
          "meta",
          "base",
          "noscript",
          "frame",
          "frameset",
          "applet");

  private static String clean(String input) {
    return RichText.clean(input, OWASP);
  }

  static Stream<Case> allCases() {
    return LotBRichTextCorpus.all().stream();
  }

  static Stream<Case> sanitizedCases() {
    return LotBRichTextCorpus.all().stream().filter(c -> c.html() && c.hasOutput());
  }

  static Stream<Case> cases(String group) {
    return LotBRichTextCorpus.group(group).stream();
  }

  // ------------------------------------------------------------------ parité d'arbre avec Symfony

  @ParameterizedTest(name = "{0}")
  @MethodSource("allCases")
  @DisplayName("SC-CARD-041 — arbre identique à celui de Symfony sur chaque cas du corpus")
  void sameTreeAsSymfony(Case c) {
    String actual = clean(c.input());
    if (c.expected() == null) {
      assertThat(actual).as("%s : Symfony stocke null", c.id()).isNull();
      return;
    }
    assertThat(actual).as("%s : Symfony stocke un texte", c.id()).isNotNull();
    if (!c.html()) {
      assertThat(actual)
          .as("%s : texte ou Markdown hérité, conservé tel quel (rogné)", c.id())
          .isEqualTo(c.expected());
      return;
    }
    String difference = LotBHtmlTrees.firstDifference(c.expected(), actual);
    assertThat(difference).as("%s (%s)", c.id(), c.comment()).isNull();
  }

  // ------------------------------------------------------------------ garde-fous de sécurité

  @ParameterizedTest(name = "{0}")
  @MethodSource("sanitizedCases")
  @DisplayName(
      "SC-COMMENT-005 — HTML nettoyé : aucun on*, javascript:, url(, iframe, svg ni élément dangereux")
  void noDangerousContent(Case c) {
    String actual = clean(c.input());
    if (actual == null) {
      return;
    }
    assertSafe(c.id(), actual);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-005 — les cinq vecteurs de la spec, enveloppés dans un bloc reconnu, ne laissent aucun contenu dangereux")
  void specVectorsAreNeutralised() {
    for (String id : List.of("xss-01", "xss-02", "xss-03", "xss-06", "xss-07")) {
      Case c = LotBRichTextCorpus.byId(id);
      assertThat(c.html()).as("%s est analysé comme HTML", id).isTrue();
      String actual = clean(c.input());
      assertThat(actual).as(id).isNotNull();
      assertSafe(id, actual);
    }
  }

  @Test
  @DisplayName(
      "SC-COMMENT-005 — iframe et svg nus (sans bloc reconnu devant) : traités comme du texte hérité, stockés tels quels comme Symfony")
  void bareVectorsAreStoredAsLegacyText() {
    for (String id : List.of("xss-04", "xss-05", "legacy-06")) {
      Case c = LotBRichTextCorpus.byId(id);
      assertThat(c.html()).as("%s n'est pas reconnu comme HTML", id).isFalse();
      assertThat(clean(c.input())).as(id).isEqualTo(c.input());
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("sanitizedCases")
  @DisplayName(
      "SC-COMMENT-006 — tout lien <a> porte rel=\"noopener noreferrer\" et target=\"_blank\" forcés")
  void linksAreForced(Case c) {
    String actual = clean(c.input());
    if (actual == null) {
      return;
    }
    for (Element a : LotBHtmlTrees.elements(actual)) {
      if (a.normalName().equals("a")) {
        assertThat(a.attr("rel")).as("%s : rel", c.id()).isEqualTo("noopener noreferrer");
        assertThat(a.attr("target")).as("%s : target", c.id()).isEqualTo("_blank");
      }
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — <script> supprimé de la description, texte conservé (exemple de la spec)")
  void scriptIsRemoved() {
    assertThat(LotBHtmlTrees.canonical(clean("<p>Texte <script>alert(1)</script></p>")))
        .isEqualTo(LotBHtmlTrees.canonical("<p>Texte </p>"));
  }

  @Test
  @DisplayName("SC-CARD-005 — éditeur vide <p></p> → null, quel que soit le nettoyeur")
  void emptyParagraphIsNull() {
    assertThat(clean("<p></p>")).isNull();
    assertThat(clean("<p><br></p>")).isNull();
    assertThat(clean("<p><script>alert(1)</script></p>")).isNull();
  }

  // ------------------------------------------------------------------ écarts de politique connus

  @Test
  @DisplayName(
      "SC-CARD-041 — élément non autorisé supprimé AVEC son contenu (h4, del, table, form), comme Symfony, pas seulement sa balise")
  void unknownElementsAreDroppedWithTheirContent() {
    assertThat(LotBHtmlTrees.canonical(clean("<h1>Titre</h1><h4>Niveau 4</h4>")))
        .isEqualTo(LotBHtmlTrees.canonical("<h1>Titre</h1>"));
    assertThat(LotBHtmlTrees.canonical(clean("<p>a <del>barré</del> b</p>")))
        .isEqualTo(LotBHtmlTrees.canonical("<p>a  b</p>"));
    assertThat(clean("<div><table><tbody><tr><td>cellule</td></tr></tbody></table></div>"))
        .isNull();
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — lien au schéma refusé : l'attribut href disparaît, la balise <a> et son texte restent (rel et target forcés)")
  void refusedSchemeKeepsTheAnchor() {
    assertThat(LotBHtmlTrees.canonical(clean("<a href=\"javascript:alert(1)\">x</a>")))
        .isEqualTo(
            LotBHtmlTrees.canonical("<a rel=\"noopener noreferrer\" target=\"_blank\">x</a>"));
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — URL normalisées comme Symfony : schéma en minuscules, espaces encodés (%20), href avec blancs autour refusé")
  void urlNormalisation() {
    assertThat(LotBHtmlTrees.canonical(clean("<a href=\"HTTP://EXEMPLE.FR/Path\">x</a>")))
        .contains("href=\"http://EXEMPLE.FR/Path\"");
    assertThat(LotBHtmlTrees.canonical(clean("<a href=\"https://exemple.fr/a b\">x</a>")))
        .contains("href=\"https://exemple.fr/a%20b\"");
    assertThat(LotBHtmlTrees.canonical(clean("<a href=\"  https://exemple.fr  \">x</a>")))
        .doesNotContain("href");
  }

  // ------------------------------------------------------------------ limite d'entrée (200 000
  // octets)

  @ParameterizedTest(name = "{0}")
  @MethodSource("bigCases")
  @DisplayName(
      "SC-CARD-041 — au-delà de 200 000 octets : troncature silencieuse avant l'analyse (comportement réel de Symfony), jamais d'erreur ni de refus")
  void inputLimit(Case c) {
    String actual = clean(c.input());
    if (c.html()) {
      assertThat(actual).as(c.id()).isNotNull();
      assertThat(LotBHtmlTrees.firstDifference(c.expected(), actual)).as(c.id()).isNull();
    } else {
      assertThat(actual)
          .as("%s : texte hérité, ni tronqué ni refusé", c.id())
          .isEqualTo(c.expected());
    }
  }

  static Stream<Case> bigCases() {
    return cases("big");
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — limite de 200 000 octets : 200 000 passe entier, 200 001 perd le dernier octet, le script placé après la limite n'est jamais lu")
  void limitBoundaries() {
    Case exact = LotBRichTextCorpus.byId("big-01");
    assertThat(exact.input().getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(200_000);
    assertThat(clean(exact.input())).hasSize(200_000);
    Case over = LotBRichTextCorpus.byId("big-02");
    assertThat(over.input().getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(200_001);
    String cut = clean(over.input());
    assertThat(cut).startsWith("<p>").endsWith("</p>");
    assertThat(cut.chars().filter(ch -> ch == 'a').count()).isEqualTo(199_994);
    String afterLimit = clean(LotBRichTextCorpus.byId("big-09").input());
    assertThat(afterLimit.toLowerCase(Locale.ROOT)).doesNotContain("script");
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — troncature à une frontière de caractère UTF-8 (2, 3 et 4 octets) : jamais de caractère coupé ni de sortie vide")
  void truncationKeepsCharactersWhole() {
    for (String id : List.of("big-04", "big-07", "big-08")) {
      Case c = LotBRichTextCorpus.byId(id);
      String actual = clean(c.input());
      assertThat(actual).as(id).isNotNull().doesNotContain("�");
      assertThat(LotBHtmlTrees.firstDifference(c.expected(), actual)).as(id).isNull();
    }
  }

  // ------------------------------------------------------------------ le corpus lui-même (vert)

  @Test
  @DisplayName(
      "SC-CARD-041 — le corpus vient de symfony/html-sanitizer 8.1 et ses propres sorties respectent les garde-fous")
  void corpusIsConsistent() {
    assertThat(LotBRichTextCorpus.sanitizerVersion()).startsWith("v8.1.");
    assertThat(LotBRichTextCorpus.all()).hasSizeGreaterThanOrEqualTo(150);
    sanitizedCases().forEach(c -> assertSafe(c.id() + " (sortie de Symfony)", c.expected()));
  }

  // ------------------------------------------------------------------ garde-fous

  private static void assertSafe(String label, String html) {
    String lower = html.toLowerCase(Locale.ROOT);
    for (String needle :
        List.of("javascript:", "vbscript:", "url(", "<iframe", "<svg", "<script")) {
      assertThat(lower.contains(needle)).as("%s : contient %s", label, needle).isFalse();
    }
    for (Element e : LotBHtmlTrees.elements(html)) {
      assertThat(FORBIDDEN_ELEMENTS.contains(e.normalName()))
          .as("%s : élément <%s> interdit", label, e.normalName())
          .isFalse();
      for (Attribute a : e.attributes()) {
        String name = a.getKey().toLowerCase(Locale.ROOT);
        assertThat(name.startsWith("on"))
            .as("%s : attribut %s sur <%s>", label, name, e.normalName())
            .isFalse();
        String value = a.getValue().replaceAll("[\\s\\x00-\\x1f]", "").toLowerCase(Locale.ROOT);
        for (String bad : List.of("javascript:", "data:", "vbscript:")) {
          assertThat(value.startsWith(bad))
              .as("%s : valeur de %s commence par %s", label, name, bad)
              .isFalse();
        }
        for (String bad : List.of("url(", "expression(")) {
          assertThat(value.contains(bad))
              .as("%s : valeur de %s contient %s", label, name, bad)
              .isFalse();
        }
      }
    }
  }
}
