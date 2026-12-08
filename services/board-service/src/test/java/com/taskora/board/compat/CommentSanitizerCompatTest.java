package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.support.LotBHtmlTrees;
import com.taskora.board.support.LotBRichTextCorpus;
import com.taskora.board.support.LotBRichTextCorpus.Case;
import io.restassured.response.Response;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-COMMENT-005, SC-COMMENT-006, SC-COMMENT-014 (compatibilité) — chaque cas du corpus partagé
 * {@code rich-text-corpus} (hors groupe {@code big}) posté en commentaire sur Symfony puis sur
 * board-service (même carte, même base) : même statut, même message d'erreur, contenus stockés aux
 * arbres équivalents (B-ADR-7 point 4 : comparaison par arbre, jamais par octets).
 *
 * <p>Joué avec {@code -Dcompat.t4.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t4.enabled", matches = "true")
class CommentSanitizerCompatTest {
  static Account alice;
  static int card;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Nettoyage T4");
    int board = T2Compat.createBoard(SYMFONY, alice, "Nettoyage T4");
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Carte nettoyage T4").get("id").asInt();
  }

  static Stream<Case> cases() {
    return LotBRichTextCorpus.all().stream()
        .filter(c -> c.input() != null)
        .filter(c -> !"big".equals(c.group()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName(
      "SC-COMMENT-005 — même statut et contenu stocké de même arbre sur les deux amonts, pour chaque cas du corpus partagé")
  void sameStoredContent(Case c) {
    String body = T4Compat.content(c.input());
    String path = "/api/cards/" + card + "/comments";
    Response s = send(SYMFONY, alice, "POST", path, body);
    Response b = send(BOARD, alice, "POST", path, body);
    assertThat(b.statusCode())
        .as("%s : statut (Symfony : %s)", c.id(), s.asString())
        .isEqualTo(s.statusCode());
    if (s.statusCode() != 201) {
      assertThat(json(b)).as(c.id()).isEqualTo(json(s));
      return;
    }
    String expected = json(s).get("content").asString();
    String actual = json(b).get("content").asString();
    if (c.html()) {
      assertThat(LotBHtmlTrees.firstDifference(expected, actual)).as(c.id()).isNull();
    } else {
      assertThat(actual).as(c.id()).isEqualTo(expected);
    }
  }
}
