package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-CARD-042 — l'instant d'échéance choisi est conservé. DIVERGENCE VOULUE E31 (B-ADR-11 §2,
 * option b, ordre de travail §1.4, {@code INTENTIONAL_DIVERGENCES} : « E31-T2-dueDate-relue » et «
 * E31-T2-filtres-due ») : board-service lit et écrit {@code card.due_date} en UTC et l'expose
 * {@code …+00:00} ; Symfony écrit l'heure murale UTC (sans fuseau) puis la relit comme heure de
 * Paris, d'où un décalage d'une à deux heures. Ce test :
 *
 * <ul>
 *   <li>exclut du miroir la valeur de {@code dueDate} relue et les filtres {@code due=overdue|day|
 *       week|month} (E31) ;
 *   <li>vérifie qu'à l'exception de cette valeur, les fiches, pages et historiques sont identiques
 *       ;
 *   <li>vérifie la correction côté board-service : l'heure murale UTC écrite par Symfony est relue
 *       comme UTC, l'été comme l'hiver (aucun décalage de fuseau).
 * </ul>
 *
 * Joué avec {@code -Dcompat.t2.enabled=true}.
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class DueDateCompatTest {
  static Account alice;
  static int board;
  static int list;

  @BeforeAll
  static void dataset() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Échéance");
    board = T2Compat.createBoard(SYMFONY, alice, "Échéances");
    list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
  }

  /** Copie sans {@code dueDate} (E31 : valeur relue, divergence voulue exclue du miroir). */
  private static JsonNode withoutDueDate(JsonNode n) {
    JsonNode copy = n.deepCopy();
    if (copy instanceof ObjectNode o) {
      o.remove("dueDate");
    }
    return copy;
  }

  /** Partie date et heure locale d'une date ATOM (sans le décalage). */
  private static String wallTime(String atom) {
    return atom.substring(0, 19);
  }

  private static int newCard(String title) {
    return T2Compat.createCard(SYMFONY, alice, list, title).get("id").asInt();
  }

  @Test
  @DisplayName(
      "SC-CARD-042 (E31) — échéance d'hiver écrite par Symfony (01/12/2026 16:00 UTC) : board-service la relit …T16:00:00+00:00 ; le reste de la fiche est identique des deux côtés")
  void winterDueDateWrittenBySymfonyIsReadAsUtc() {
    int card = newCard("Hiver");
    T2Compat.patchCard(SYMFONY, alice, card, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}");

    JsonNode viaBoard = T2Compat.getCard(BOARD, alice, card);
    JsonNode viaSymfony = T2Compat.getCard(SYMFONY, alice, card);
    assertThat(viaBoard.get("dueDate").asString()).isEqualTo("2026-12-01T16:00:00+00:00");
    // E31 : Symfony relit l'heure murale UTC comme heure de Paris ; l'heure murale reste la même.
    assertThat(wallTime(viaSymfony.get("dueDate").asString())).isEqualTo("2026-12-01T16:00:00");
    assertThat(withoutDueDate(viaBoard)).isEqualTo(withoutDueDate(viaSymfony));
  }

  @Test
  @DisplayName(
      "SC-CARD-042 (E31) — échéance d'été écrite par Symfony (01/07/2026 15:00 UTC) : board-service la relit …T15:00:00+00:00, aucun décalage de l'heure d'été")
  void summerDueDateWrittenBySymfonyIsReadAsUtc() {
    int card = newCard("Été");
    T2Compat.patchCard(SYMFONY, alice, card, "{\"dueDate\":\"2026-07-01T15:00:00.000Z\"}");

    JsonNode viaBoard = T2Compat.getCard(BOARD, alice, card);
    JsonNode viaSymfony = T2Compat.getCard(SYMFONY, alice, card);
    assertThat(viaBoard.get("dueDate").asString()).isEqualTo("2026-07-01T15:00:00+00:00");
    assertThat(wallTime(viaSymfony.get("dueDate").asString())).isEqualTo("2026-07-01T15:00:00");
    assertThat(withoutDueDate(viaBoard)).isEqualTo(withoutDueDate(viaSymfony));
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — échéance choisie via board-service (01/12/2026 17:00 à Paris = …T16:00:00.000Z) : relue …T16:00:00+00:00, même heure murale côté Symfony, aller-retour identique")
  void dueDateWrittenByBoardServiceIsKeptAsChosen() {
    int card = newCard("Aller-retour");
    Response patched =
        send(
            BOARD,
            alice,
            "PATCH",
            "/api/cards/" + card,
            "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}");
    assertThat(patched.statusCode()).as(patched.asString()).isEqualTo(200);
    assertThat(json(patched).get("dueDate").asString()).isEqualTo("2026-12-01T16:00:00+00:00");
    assertThat(T2Compat.getCard(BOARD, alice, card).get("dueDate").asString())
        .isEqualTo("2026-12-01T16:00:00+00:00");
    assertThat(wallTime(T2Compat.getCard(SYMFONY, alice, card).get("dueDate").asString()))
        .as("Symfony relit la même heure murale (E31 : seul son décalage diffère)")
        .isEqualTo("2026-12-01T16:00:00");

    // Une date avec décalage est ramenée à l'instant UTC (E31) ; sans zone → UTC ; date seule →
    // minuit UTC.
    for (String[] c :
        new String[][] {
          {"2026-12-01T17:00:00+01:00", "2026-12-01T16:00:00+00:00"},
          {"2026-12-01T16:00:00", "2026-12-01T16:00:00+00:00"},
          {"2026-12-01", "2026-12-01T00:00:00+00:00"},
          {"2026-12-01T16:00:00.987Z", "2026-12-01T16:00:00+00:00"}
        }) {
      Response r =
          send(BOARD, alice, "PATCH", "/api/cards/" + card, "{\"dueDate\":\"" + c[0] + "\"}");
      assertThat(r.statusCode()).as("%s : %s", c[0], r.asString()).isEqualTo(200);
      assertThat(json(r).get("dueDate").asString()).as(c[0]).isEqualTo(c[1]);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — dueDate:null retire l'échéance et écrit due_removed : même historique des deux côtés (entrées due_set puis due_removed)")
  void removingTheDueDateWritesDueRemovedOnBothUpstreams() {
    List<List<String>> typesByUpstream = new ArrayList<>();
    for (String base : new String[] {SYMFONY, BOARD}) {
      int card = newCard("Retrait " + base.hashCode());
      T2Compat.patchCard(base, alice, card, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}");
      JsonNode removed = T2Compat.patchCard(base, alice, card, "{\"dueDate\":null}");
      assertThat(removed.get("dueDate").isNull()).as("échéance retirée par %s", base).isTrue();

      Response viaSymfony = send(SYMFONY, alice, "GET", "/api/cards/" + card + "/activity", null);
      Response viaBoard = send(BOARD, alice, "GET", "/api/cards/" + card + "/activity", null);
      assertThat(json(viaBoard))
          .as("historique lu par les deux amonts")
          .isEqualTo(json(viaSymfony));
      List<String> types = new ArrayList<>();
      json(viaBoard).get("items").forEach(i -> types.add(i.get("type").asString()));
      typesByUpstream.add(types);
    }
    assertThat(typesByUpstream.get(1)).isEqualTo(typesByUpstream.getFirst());
    assertThat(typesByUpstream.get(1)).containsSubsequence("due_removed", "due_set");
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — page de cartes d'une liste : mêmes cartes et même ordre des deux côtés, valeur de dueDate exclue (E31)")
  void cardPageIsIdenticalExceptTheDueDateValue() {
    int due = newCard("Page échéance");
    T2Compat.patchCard(SYMFONY, alice, due, "{\"dueDate\":\"2026-12-01T16:00:00.000Z\"}");
    JsonNode viaSymfony =
        json(send(SYMFONY, alice, "GET", "/api/lists/" + list + "/cards?limit=200", null));
    JsonNode viaBoard =
        json(send(BOARD, alice, "GET", "/api/lists/" + list + "/cards?limit=200", null));
    assertThat(viaBoard.get("total")).isEqualTo(viaSymfony.get("total"));
    assertThat(viaBoard.get("hasMore")).isEqualTo(viaSymfony.get("hasMore"));
    assertThat(viaBoard.get("items")).hasSameSizeAs(viaSymfony.get("items"));
    for (int i = 0; i < viaSymfony.get("items").size(); i++) {
      assertThat(withoutDueDate(viaBoard.get("items").get(i)))
          .as("carte %d de la page", i)
          .isEqualTo(withoutDueDate(viaSymfony.get("items").get(i)));
    }
  }
}
