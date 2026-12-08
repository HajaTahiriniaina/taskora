package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.compat.T4Compat.Upload;
import io.restassured.response.Response;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-BOARD-023 (T4) — écritures croisées des deux amonts sur la même base : commentaire posté par
 * board-service puis supprimé par Symfony, et inversement ; pièce jointe de commentaire créée par
 * board-service puis renommée et supprimée par Symfony ; {@code verify} sans nouvelle violation
 * avant et après ({@code -Dcompat.board.verify.command}), lectures identiques des deux côtés.
 *
 * <p>Joué avec {@code -Dcompat.t4.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t4.enabled", matches = "true")
class T4CrossWritesCompatTest {
  static Account alice;
  static Account bob;
  static int board;
  static int card;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Croisée T4");
    bob = CompatStack.register("Bob Croisé T4");
    board = T2Compat.createBoard(SYMFONY, alice, "Écritures croisées T4");
    T2Compat.addMember(alice, board, bob);
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    card = T2Compat.createCard(SYMFONY, alice, list, "Carte croisée T4").get("id").asInt();
  }

  private static void assertBothReadTheSame() {
    for (Account who : new Account[] {alice, bob}) {
      T2Compat.assertSame(who, "GET", "/api/cards/" + card, null);
      T2Compat.assertSame(who, "GET", "/api/cards/" + card + "/activity", null);
    }
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 (T4) — commentaire posté par board-service, supprimé par Symfony ; posté par Symfony, supprimé par board-service ; verify sans nouvelle violation")
  void commentsBothWays() {
    Map<String, Long> before = T2Compat.verifyCounters();
    JsonNode byBoard = T4Compat.comment(BOARD, bob, card, "<p>t4-secret-par board</p>");
    assertBothReadTheSame();
    Response del = send(SYMFONY, bob, "DELETE", "/api/comments/" + byBoard.get("id").asInt(), null);
    assertThat(del.statusCode()).as(del.asString()).isEqualTo(204);

    JsonNode bySymfony = T4Compat.comment(SYMFONY, bob, card, "<p>t4-secret-par Symfony</p>");
    assertBothReadTheSame();
    Response del2 =
        send(BOARD, alice, "DELETE", "/api/comments/" + bySymfony.get("id").asInt(), null);
    assertThat(del2.statusCode()).as(del2.asString()).isEqualTo(204);
    assertBothReadTheSame();
    assertThat(T2Compat.getCard(SYMFONY, alice, card).get("comments")).isEmpty();
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(before, T2Compat.verifyCounters());
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 (T4) — pièce jointe de commentaire créée par board-service, renommée puis supprimée par Symfony ; le commentaire reste ; verify sans nouvelle violation")
  void commentAttachmentRenamedAndDeletedBySymfony() {
    Map<String, Long> before = T2Compat.verifyCounters();
    Upload pdf = T4Compat.uploadPdf(bob, "croisé.pdf");
    JsonNode c =
        T4Compat.comment(
            BOARD, bob, card, "<p><a href=\"" + pdf.url() + "\">📎 croisé.pdf</a></p>");
    int attachment = c.get("attachments").get(0).get("id").asInt();
    assertBothReadTheSame();

    Response renamed =
        send(SYMFONY, bob, "PATCH", "/api/attachments/" + attachment, "{\"name\":\"Renommé\"}");
    assertThat(renamed.statusCode()).as(renamed.asString()).isEqualTo(200);
    assertThat(json(renamed).get("name").asString()).isEqualTo("Renommé.pdf");
    assertBothReadTheSame();

    Response deleted = send(SYMFONY, bob, "DELETE", "/api/attachments/" + attachment, null);
    assertThat(deleted.statusCode()).as(deleted.asString()).isLessThan(300);
    assertBothReadTheSame();
    boolean commentStillThere = false;
    for (JsonNode x : T2Compat.getCard(BOARD, alice, card).get("comments")) {
      commentStillThere |= x.get("id").asInt() == c.get("id").asInt();
    }
    assertThat(commentStillThere).as("le commentaire reste").isTrue();
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(before, T2Compat.verifyCounters());
  }
}
