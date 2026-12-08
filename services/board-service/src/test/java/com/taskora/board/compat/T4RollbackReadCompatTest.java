package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.compat.T4Compat.Upload;
import io.restassured.response.Response;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-COMMENT-020 — retour arrière de T4 : des commentaires (HTML, texte, mention, fichiers) et
 * leurs pièces jointes et activités sont écrits par board-service ; Symfony les relit à l'identique
 * (fiche, historique), puis en écrit et en supprime ; board-service relit ces écritures à
 * l'identique. Une pièce jointe de commentaire créée par board-service et une créée par Symfony à
 * partir du même genre de fichier ont les mêmes colonnes (hors id, clé, dates, commentaire).
 *
 * <p>Joué avec {@code -Dcompat.t4.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t4.enabled", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class T4RollbackReadCompatTest {
  static Account alice;
  static Account bob;
  static int board;
  static int card;
  static int boardComment;
  static int boardAttachment;

  private static Response onBoard(Account who, String method, String path, String body) {
    Response r = send(BOARD, who, method, path, body);
    assertThat(r.statusCode())
        .as("%s %s sur board-service : %s", method, path, r.asString())
        .isLessThan(300);
    return r;
  }

  @BeforeAll
  static void writtenByBoardService() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Retour T4");
    bob = CompatStack.register("Bob Retour T4");
    board = T2Compat.createBoard(SYMFONY, alice, "Retour arrière T4");
    T2Compat.addMember(alice, board, bob);
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Carte retour T4").get("id").asInt();
    String c = "/api/cards/" + card + "/comments";
    Upload png = T4Compat.uploadPng(alice, "retour-é.png");
    Upload pdf = T4Compat.uploadPdf(alice, "retour.pdf");
    JsonNode created =
        json(
            onBoard(
                alice,
                "POST",
                c,
                T4Compat.content(
                    "<p>t4-secret-retour <img src=\""
                        + png.url()
                        + "\" alt=\"Photo é\"><a href=\""
                        + pdf.url()
                        + "\">📎 retour.pdf</a> @Bob Retour T4</p>")));
    boardComment = created.get("id").asInt();
    boardAttachment = created.get("attachments").get(0).get("id").asInt();
    onBoard(bob, "POST", c, T4Compat.content("t4-secret-texte hérité **md**"));
  }

  @Test
  @Order(1)
  @DisplayName(
      "SC-COMMENT-020 — écritures de board-service relues par Symfony à l'identique : fiche, historique (owner et member)")
  void symfonyReadsBoardServiceWrites() {
    for (Account who : new Account[] {alice, bob}) {
      T2Compat.assertSame(who, "GET", "/api/cards/" + card, null);
      T2Compat.assertSame(who, "GET", "/api/cards/" + card + "/activity", null);
      T2Compat.assertSame(who, "GET", "/api/boards/" + board, null);
    }
    JsonNode detail = T2Compat.getCard(SYMFONY, alice, card);
    assertThat(detail.get("commentCount").asInt()).isEqualTo(2);
    assertThat(detail.get("attachmentCount").asInt()).isEqualTo(2);
  }

  @Test
  @Order(2)
  @DisplayName(
      "SC-COMMENT-020 — pièce jointe de commentaire : mêmes colonnes (nom, type, taille, image, miniature, extension, auteur) que celle que Symfony crée pour le même fichier")
  void sameAttachmentColumns() {
    Upload png = T4Compat.uploadPng(alice, "retour-é.png");
    JsonNode bySymfony =
        T4Compat.comment(
            SYMFONY, alice, card, "<p><img src=\"" + png.url() + "\" alt=\"Photo é\"></p>");
    JsonNode symfonyAtt = bySymfony.get("attachments");
    JsonNode detail = T2Compat.getCard(SYMFONY, alice, card);
    JsonNode boardAtt = null;
    JsonNode symfonyRow = null;
    for (JsonNode a : detail.get("attachments")) {
      if (a.get("id").asInt() == boardAttachment) {
        boardAtt = a;
      }
      if (a.get("commentId").asInt() == bySymfony.get("id").asInt()) {
        symfonyRow = a;
      }
    }
    assertThat(boardAtt).isNotNull();
    assertThat(symfonyRow).isNotNull();
    assertThat(symfonyAtt == null || symfonyAtt.isArray()).isTrue();
    assertThat(withoutVolatile(boardAtt)).isEqualTo(withoutVolatile(symfonyRow));
  }

  private static JsonNode withoutVolatile(JsonNode a) {
    ObjectNode o = (ObjectNode) a.deepCopy();
    for (String f : List.of("id", "url", "createdAt", "commentId")) {
      o.remove(f);
    }
    return o;
  }

  @Test
  @Order(3)
  @DisplayName(
      "SC-COMMENT-020 — Symfony commente et supprime le commentaire de board-service (cascade) ; board-service relit à l'identique")
  void boardServiceReadsSymfonyWrites() {
    Response del = send(SYMFONY, alice, "DELETE", "/api/comments/" + boardComment, null);
    assertThat(del.statusCode()).as(del.asString()).isEqualTo(204);
    T4Compat.comment(SYMFONY, bob, card, "<p>t4-secret-par Symfony @Alice Retour T4</p>");
    for (Account who : new Account[] {alice, bob}) {
      T2Compat.assertSame(who, "GET", "/api/cards/" + card, null);
      T2Compat.assertSame(who, "GET", "/api/cards/" + card + "/activity", null);
    }
    JsonNode detail = T2Compat.getCard(BOARD, alice, card);
    for (JsonNode a : detail.get("attachments")) {
      assertThat(a.get("id").asInt())
          .as("pièces jointes supprimées par cascade")
          .isNotEqualTo(boardAttachment);
    }
  }
}
