package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotBRichTextCorpus;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Règles du domaine de {@code RichText::clean} (B-ADR-7 point 2), isolées du nettoyeur OWASP par un
 * nettoyeur injecté : détection HTML, {@code trim} de PHP, texte hérité inchangé, filtre des
 * styles, {@code null} pour un éditeur vide.
 */
class RichTextRulesTest {
  private static final UnaryOperator<String> IDENTITY = s -> s;
  private static final UnaryOperator<String> MUST_NOT_BE_CALLED =
      s -> {
        throw new AssertionError("le nettoyeur ne doit pas être appelé pour : " + s);
      };

  static Stream<LotBRichTextCorpus.Case> corpusInputs() {
    return LotBRichTextCorpus.all().stream().filter(c -> c.input() != null);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("corpusInputs")
  @DisplayName(
      "SC-CARD-041 — isHtml : même décision que RichText::isHtml de Symfony sur tout le corpus")
  void isHtmlMatchesSymfony(LotBRichTextCorpus.Case c) {
    assertThat(RichText.isHtml(PhpString.trim(c.input())))
        .as("isHtml de %s", c.id())
        .isEqualTo(c.html());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "<p>x",
        "<P>x",
        "<h1>x",
        "<h6 class=a>x",
        "<ul>",
        "<ol>",
        "<blockquote>",
        "<pre>",
        "<div>",
        "<hr>",
        "<hr/>",
        "<img src=x>",
        "<span>",
        "<strong>",
        "<em>",
        "<a href=x>",
        "<br>",
        "<br/>",
        "<p\n>",
        "  <p>",
        "\n\t<em>"
      })
  @DisplayName(
      "SC-CARD-005 — isHtml : balises de l'éditeur reconnues (casse, espaces, / ou > ou blanc après le nom)")
  void recognisedStarts(String value) {
    assertThat(RichText.isHtml(value)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "texte",
        "<b>x</b>",
        "<i>x</i>",
        "<u>x",
        "<script>",
        "<iframe>",
        "<svg>",
        "<h7>",
        "<h0>",
        "<pre",
        "<p",
        "<pp>",
        "<spanx>",
        "<table>",
        "<li>",
        "< p>",
        "texte <p>x</p>",
        "# <p>",
        " <p>",
        "﻿<p>"
      })
  @DisplayName("SC-CARD-005 — isHtml : tout autre début est du texte ou du Markdown hérité")
  void unrecognisedStarts(String value) {
    assertThat(RichText.isHtml(value)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-CARD-005 — null, vide et blancs de PHP (espace, \\t, \\n, \\r, \\0, \\x0B) → null, sans appeler le nettoyeur")
  void blankValuesAreNull() {
    assertThat(RichText.clean(null, MUST_NOT_BE_CALLED)).isNull();
    assertThat(RichText.clean("", MUST_NOT_BE_CALLED)).isNull();
    assertThat(RichText.clean(" \t\n\r\u0000\u000B", MUST_NOT_BE_CALLED)).isNull();
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — trim de PHP et non de Java : U+00A0, saut de page et espaces Unicode ne sont pas retirés")
  void trimIsPhpTrim() {
    assertThat(RichText.clean(" ", MUST_NOT_BE_CALLED)).isEqualTo(" ");
    assertThat(RichText.clean("\f", MUST_NOT_BE_CALLED)).isEqualTo("\f");
    assertThat(RichText.clean(" x ", MUST_NOT_BE_CALLED)).isEqualTo(" x ");
    assertThat(RichText.clean("\u0000texte\u000B", MUST_NOT_BE_CALLED)).isEqualTo("texte");
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — Markdown et texte hérités : conservés tels quels (rognés), jamais nettoyés")
  void legacyTextIsStoredAsIs() {
    assertThat(RichText.clean("  # Titre\n\n**gras** <b>x</b>  ", MUST_NOT_BE_CALLED))
        .isEqualTo("# Titre\n\n**gras** <b>x</b>");
    assertThat(RichText.clean("<script>alert(1)</script>", MUST_NOT_BE_CALLED))
        .isEqualTo("<script>alert(1)</script>");
    assertThat(RichText.clean("<iframe src=x>", MUST_NOT_BE_CALLED)).isEqualTo("<iframe src=x>");
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — le nettoyeur reçoit le texte rogné, une seule fois, et sa sortie est celle qui est stockée")
  void sanitizerReceivesTheTrimmedText() {
    List<String> seen = new ArrayList<>();
    String result =
        RichText.clean(
            "  \n<p>Bonjour</p>\t ",
            s -> {
              seen.add(s);
              return "<p>propre</p>";
            });
    assertThat(seen).containsExactly("<p>Bonjour</p>");
    assertThat(result).isEqualTo("<p>propre</p>");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "<p></p>",
        "<p> </p>",
        "<p>\t\n</p>",
        "<p><br></p>",
        "<p><br /></p>",
        "<p></p><p></p>",
        "<h1></h1>",
        "<p><strong></strong></p>",
        "<ul><li></li></ul>",
        "<p><!-- c --></p>"
      })
  @DisplayName("SC-CARD-005 — éditeur vide (<p></p>…) → null")
  void emptyEditorIsNull(String sanitized) {
    assertThat(RichText.clean("<p>x</p>", s -> sanitized)).isNull();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "<p>0</p>",
        "<p>&nbsp;</p>",
        "<p> </p>",
        "<p>​</p>",
        "<p><img src=\"/uploads/a.png\"></p>",
        "<p><img></p>",
        "<hr>",
        "<hr />",
        "<p><input type=\"checkbox\"></p>",
        "<p>x</p>"
      })
  @DisplayName(
      "SC-CARD-005 — texte, entité, img, hr ou input : contenu conservé (strip_tags garde img, hr, input ; trim de PHP)")
  void contentIsKept(String sanitized) {
    assertThat(RichText.clean("<p>x</p>", s -> sanitized)).isEqualTo(sanitized);
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — styles : seuls color, background-color et text-align passent, réécrits « nom: valeur ; … » (noms en minuscules)")
  void stylesAreFiltered() {
    assertThat(
            RichText.clean(
                "<p>x</p>",
                s -> "<p style=\"color:red;position:fixed;TEXT-ALIGN: Center;top:0\">x</p>"))
        .isEqualTo("<p style=\"color: red; text-align: Center\">x</p>");
    assertThat(
            RichText.clean(
                "<p>x</p>",
                s ->
                    "<span style=\"COLOR: #FFF; Background-Color: rgb(1, 2, 3); color: var(--a-1);"
                        + " color: rgba(1,2,3,.5)\">x</span>"))
        .isEqualTo(
            "<span style=\"color: #FFF; background-color: rgb(1, 2, 3); color: var(--a-1); color:"
                + " rgba(1,2,3,.5)\">x</span>");
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — styles : aucune déclaration gardée → attribut retiré ; déclaration refusée (!important, url(), expression, start, hexa trop long)")
  void rejectedStylesDisappear() {
    for (String style :
        List.of(
            "width:100px",
            "color: red !important",
            "background-color: url(x)",
            "color: expression(alert(1))",
            "text-align: start",
            "color: #123456789",
            "color: \"red\"",
            "font-size: 20px")) {
      assertThat(RichText.clean("<p>x</p>", s -> "<p style=\"" + style + "\">x</p>"))
          .as(style)
          .isEqualTo("<p>x</p>");
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — styles : entités décodées avant le découpage (&#59; = point-virgule), doublons conservés")
  void styleEntitiesAreDecoded() {
    assertThat(
            RichText.clean("<p>x</p>", s -> "<p style=\"color: red&#59; text-align: left\">x</p>"))
        .isEqualTo("<p style=\"color: red; text-align: left\">x</p>");
    assertThat(RichText.clean("<p>x</p>", s -> "<p style=\"color:red;;color:blue;\">x</p>"))
        .isEqualTo("<p style=\"color: red; color: blue\">x</p>");
  }

  @Test
  @DisplayName(
      "SC-CARD-041 — le nettoyeur n'est pas appelé deux fois et le résultat n'est jamais tronqué par le domaine")
  void domainDoesNotTruncate() {
    String big = "<p>" + "a".repeat(250_000) + "</p>";
    String result = RichText.clean(big, IDENTITY);
    assertThat(result).isEqualTo(big);
  }
}
