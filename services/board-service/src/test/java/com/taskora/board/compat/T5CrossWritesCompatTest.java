package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.board.compat.CompatStack.Account;
import com.taskora.board.compat.T4Compat.Upload;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;

/**
 * SC-BOARD-023 (T5) — écritures croisées des deux amonts sur la même base : élément mis dans la
 * corbeille par Symfony et supprimé définitivement par board-service, et inversement ; restauration
 * par Symfony puis suppression refusée par board-service ; fichier d'une pièce jointe supprimé du
 * stockage après la purge par board-service (outbox puis {@code /internal/storage/release} de
 * Symfony) ; {@code verify} sans nouvelle violation avant et après ({@code
 * -Dcompat.board.verify.command}). Jamais d'élément antidaté.
 *
 * <p>Joué avec {@code -Dcompat.t5.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t5.enabled", matches = "true")
class T5CrossWritesCompatTest {
  static Account alice;
  static Account bob;
  static int board;
  static int list;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Croisée T5");
    bob = CompatStack.register("Bob Croisé T5");
    board = T2Compat.createBoard(SYMFONY, alice, "Écritures croisées T5");
    T2Compat.addMember(alice, board, bob);
    list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
  }

  private static int newCard(String title) {
    return T2Compat.createCard(SYMFONY, alice, list, title).get("id").asInt();
  }

  private static Response del(String base, Account who, String path) {
    return send(base, who, "DELETE", path, null);
  }

  private static void assertBothReadTheSame() {
    for (Account who : new Account[] {alice, bob}) {
      T2Compat.assertSame(who, "GET", "/api/boards/" + board, null);
      T2Compat.assertSame(who, "GET", "/api/boards/" + board + "/trash", null);
    }
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 (T5) — carte mise dans la corbeille par board-service, supprimée par Symfony ; mise dans la corbeille par Symfony, supprimée par board-service ; lectures identiques, verify sans nouvelle violation")
  void trashedByOneDeletedByTheOther() {
    Map<String, Long> before = T2Compat.verifyCounters();
    int a = newCard("T5 corbeille board");
    assertThat(del(BOARD, alice, "/api/cards/" + a).statusCode()).isEqualTo(204);
    assertBothReadTheSame();
    assertThat(del(SYMFONY, alice, "/api/trash/cards/" + a).statusCode()).isEqualTo(204);
    assertBothReadTheSame();

    int b = newCard("T5 corbeille Symfony");
    assertThat(del(SYMFONY, alice, "/api/cards/" + b).statusCode()).isEqualTo(204);
    assertThat(del(BOARD, alice, "/api/trash/cards/" + b).statusCode()).isEqualTo(204);
    assertBothReadTheSame();
    assertThat(send(SYMFONY, alice, "GET", "/api/cards/" + a, null).statusCode()).isEqualTo(404);
    assertThat(send(BOARD, alice, "GET", "/api/cards/" + b, null).statusCode()).isEqualTo(404);
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(before, T2Compat.verifyCounters());
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 (T5) — carte restaurée par Symfony : la suppression définitive par board-service est refusée (404), la carte reste ; supprimée à nouveau, elle part")
  void restoredBySymfonyThenPurgeRefused() {
    int c = newCard("T5 restaurée");
    assertThat(del(SYMFONY, alice, "/api/cards/" + c).statusCode()).isEqualTo(204);
    Response restored = send(SYMFONY, alice, "POST", "/api/trash/cards/" + c + "/restore", null);
    assertThat(restored.statusCode()).as(restored.asString()).isEqualTo(200);
    Response refused = del(BOARD, alice, "/api/trash/cards/" + c);
    assertThat(refused.statusCode()).isEqualTo(404);
    assertThat(json(refused).get("error").asString())
        .isEqualTo("Cet élément n’est pas dans la corbeille.");
    assertThat(send(SYMFONY, alice, "GET", "/api/cards/" + c, null).statusCode()).isEqualTo(200);
    assertThat(del(SYMFONY, alice, "/api/cards/" + c).statusCode()).isEqualTo(204);
    assertThat(del(BOARD, alice, "/api/trash/cards/" + c).statusCode()).isEqualTo(204);
    assertBothReadTheSame();
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 (T5) — liste et tableau : mis dans la corbeille par Symfony, supprimés définitivement par board-service ; verify sans nouvelle violation")
  void listAndBoardPurgedByBoardService() {
    Map<String, Long> before = T2Compat.verifyCounters();
    int ownBoard = T2Compat.createBoard(SYMFONY, alice, "Croisé T5 tableau");
    Response created =
        send(
            SYMFONY,
            alice,
            "POST",
            "/api/boards/" + ownBoard + "/lists",
            "{\"title\":\"Liste T5\"}");
    int ownList = json(created).get("id").asInt();
    int card = T2Compat.createCard(SYMFONY, alice, ownList, "Carte de la liste").get("id").asInt();
    assertThat(del(SYMFONY, alice, "/api/lists/" + ownList).statusCode()).isEqualTo(204);
    assertThat(del(BOARD, alice, "/api/trash/lists/" + ownList).statusCode()).isEqualTo(204);
    assertThat(send(SYMFONY, alice, "GET", "/api/cards/" + card, null).statusCode()).isEqualTo(404);
    assertThat(del(SYMFONY, alice, "/api/boards/" + ownBoard).statusCode()).isEqualTo(204);
    assertThat(del(BOARD, alice, "/api/trash/boards/" + ownBoard).statusCode()).isEqualTo(204);
    assertThat(send(SYMFONY, alice, "GET", "/api/boards/" + ownBoard, null).statusCode())
        .isEqualTo(404);
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(before, T2Compat.verifyCounters());
  }

  @Test
  @DisplayName(
      "SC-BOARD-023 (T5) — fichier téléversé par Symfony, joint par board-service, carte purgée par board-service : l'outbox livre à Symfony et le fichier n'est plus servi")
  void fileReleasedAfterPurge() {
    Upload pdf = T4Compat.uploadPdf(bob, "t5-croise.pdf");
    int card = newCard("T5 fichier");
    JsonNode comment =
        T4Compat.comment(
            BOARD, bob, card, "<p><a href=\"" + pdf.url() + "\">📎 t5-croise.pdf</a></p>");
    assertThat(comment.get("attachments")).hasSize(1);
    assertThat(CompatStack.as(SYMFONY, null).get(pdf.url()).statusCode())
        .as("fichier servi avant la purge")
        .isEqualTo(200);
    assertThat(del(SYMFONY, alice, "/api/cards/" + card).statusCode()).isEqualTo(204);
    assertThat(del(BOARD, alice, "/api/trash/cards/" + card).statusCode()).isEqualTo(204);
    await()
        .atMost(Duration.ofSeconds(90))
        .pollInterval(Duration.ofSeconds(2))
        .untilAsserted(() ->
            assertThat(CompatStack.as(SYMFONY, null).get(pdf.url()).statusCode())
                .as("fichier supprimé du stockage après la livraison de l'outbox")
                .isEqualTo(404));
  }
}
