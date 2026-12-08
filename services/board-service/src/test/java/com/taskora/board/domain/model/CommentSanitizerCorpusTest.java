package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.adapter.out.html.OwaspRichTextSanitizer;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.support.LotBHtmlTrees;
import com.taskora.board.support.LotBRichTextCorpus;
import com.taskora.board.support.LotBRichTextCorpus.Case;
import com.taskora.board.support.T4Oracle;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-COMMENT-005, SC-COMMENT-006, SC-COMMENT-014 — chemin COMMENTAIRE du nettoyage ({@link
 * CommentContent#of} puis {@link RichText#clean} avec la politique réelle {@link
 * OwaspRichTextSanitizer}) contre le corpus partagé {@code rich-text-corpus} (sorties du VRAI
 * {@code symfony/html-sanitizer}) : arbres équivalents (B-ADR-7 point 4), aucun contenu dangereux,
 * liens forcés, puces de mention conservées dans les deux ordres d'attributs. Complète {@code
 * HtmlSanitizerCorpusTest} (chemin description, inchangé).
 */
class CommentSanitizerCorpusTest {
  private static final UnaryOperator<String> OWASP = new OwaspRichTextSanitizer();

  /** Chemin commentaire ; {@code null} = « Le commentaire est vide. » ou content obligatoire. */
  private static @Nullable String commentPath(@Nullable String input) {
    try {
      return RichText.clean(CommentContent.of(input), OWASP);
    } catch (ValidationException e) {
      return null;
    }
  }

  /** Cas du corpus sous la limite de 100 000 points de code (au-delà : SC-COMMENT-012). */
  static Stream<Case> cases() {
    return LotBRichTextCorpus.all().stream()
        .filter(c -> c.input() != null)
        .filter(
            c -> c.input().codePointCount(0, c.input().length()) <= CommentContent.MAX_CODE_POINTS);
  }

  static Stream<Case> sanitized() {
    return cases().filter(c -> c.html() && c.hasOutput());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-COMMENT-005 — chemin commentaire : arbre identique à celui de Symfony sur chaque cas du corpus partagé (null = commentaire refusé)")
  void sameTreeAsSymfony(Case c) {
    String actual = commentPath(c.input());
    String expected = c.expected();
    if (expected == null || PhpString.trim(expected).isEmpty()) {
      assertThat(actual).as("%s : refusé comme chez Symfony", c.id()).isNull();
      return;
    }
    assertThat(actual).as("%s", c.id()).isNotNull();
    if (!c.html()) {
      assertThat(actual).as("%s : texte conservé", c.id()).isEqualTo(expected);
      return;
    }
    assertThat(LotBHtmlTrees.firstDifference(expected, actual)).as("%s", c.id()).isNull();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("sanitized")
  @DisplayName(
      "SC-COMMENT-005 / 006 — chemin commentaire : aucun on*, javascript:, iframe, script ; tout lien porte rel=\"noopener noreferrer\" et target=\"_blank\"")
  void safeAndLinksForced(Case c) {
    String actual = commentPath(c.input());
    if (actual == null) {
      return;
    }
    for (Element e : LotBHtmlTrees.elements(actual)) {
      assertThat(e.normalName())
          .as(c.id())
          .isNotIn("script", "iframe", "svg", "object", "embed", "style");
      e.attributes()
          .forEach(a -> {
            assertThat(a.getKey().toLowerCase(java.util.Locale.ROOT))
                .as(c.id())
                .doesNotStartWith("on");
            assertThat(a.getValue().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s", ""))
                .as(c.id())
                .doesNotContain("javascript:");
          });
      if ("a".equals(e.normalName())) {
        assertThat(e.attr("rel")).as(c.id()).isEqualTo("noopener noreferrer");
        assertThat(e.attr("target")).as(c.id()).isEqualTo("_blank");
      }
    }
  }

  @Test
  @DisplayName(
      "SC-COMMENT-014 — puces de mention conservées dans les deux ordres d'attributs (oracle men-006) : data-type=\"mention\" et data-id intacts")
  void mentionsKeptInBothAttributeOrders() {
    T4Oracle.Entry e = T4Oracle.entry("men-006");
    String stored = commentPath(e.input());
    assertThat(stored).isNotNull();
    List<Element> spans =
        LotBHtmlTrees.elements(stored).stream().filter(x -> "span".equals(x.normalName())).toList();
    assertThat(spans).hasSize(3);
    assertThat(spans).allSatisfy(s -> assertThat(s.attr("data-type")).isEqualTo("mention"));
    assertThat(spans.stream().map(s -> s.attr("data-id")).toList()).containsExactly("5", "5", "2");
    assertThat(CommentMentions.chipIds(stored)).isEqualTo(e.chipIds());
  }

  @Test
  @DisplayName(
      "SC-COMMENT-005 — vecteurs XSS de la spec postés en commentaire : jamais exécutables une fois stockés")
  void specVectors() {
    for (String id : List.of("xss-01", "xss-02", "xss-03", "xss-06", "xss-07")) {
      String stored = commentPath(LotBRichTextCorpus.byId(id).input());
      if (stored == null) {
        continue;
      }
      assertThat(stored.toLowerCase(java.util.Locale.ROOT))
          .as(id)
          .doesNotContain("<script")
          .doesNotContain("onerror")
          .doesNotContain("onload")
          .doesNotContain("javascript:");
    }
  }
}
