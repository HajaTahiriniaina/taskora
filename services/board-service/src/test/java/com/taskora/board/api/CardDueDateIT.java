package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.body;
import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Sql;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-013 (échéance : valeur, activité), SC-CARD-014 (date invalide : 400 sans modification,
 * E8), SC-CARD-042 (l'instant choisi est conservé : UTC, E31, aller-retour, hiver et été, filtre
 * {@code overdue} juste à la minute). Le texte et le calendrier des notifications {@code card_due}
 * sont dans {@code CardNotificationOutboxIT}.
 */
class CardDueDateIT extends T2ApiTestBase {
  private static final int CARD = T2Fixture.CARD_C; // 3003 : sans échéance, sans assigné
  private static final int ASSIGNED = T2Fixture.F_FIELD_VALUE; // 3014 : Carla et Marc

  private Response due(int cardId, String rawValue) {
    return t2.updateCard(owner(), cardId, "{\"dueDate\":" + rawValue + "}");
  }

  private static long cardDueMessages() {
    return T2Sql.outboxPayloadsFor("symfony-notifications").stream()
        .filter(n -> "card_due".equals(n.path("type").asString()))
        .count();
  }

  // ------------------------------------------------------------------ SC-CARD-042 / 013 : UTC

  @Test
  @DisplayName(
      "SC-CARD-042 — 01/12/2026 17:00 à Paris envoyé en 2026-12-01T16:00:00.000Z : écrit 16:00 (UTC), relu …T16:00:00+00:00, même instant")
  void winterInstantIsKept() {
    long before = LotBCards.lastActivityId();
    Response r = due(CARD, "\"2026-12-01T16:00:00.000Z\"");
    assertStatus(r, 200);
    assertAtom(json(r).get("dueDate"), "2026-12-01T16:00:00+00:00");
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2026-12-01 16:00:00");
    assertAtom(json(t2.getCard(owner(), CARD)).get("dueDate"), "2026-12-01T16:00:00+00:00");
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(
        entries.getFirst(), "due_set", "{\"due\":\"2026-12-01T16:00:00+00:00\"}", 1);
  }

  @Test
  @DisplayName(
      "SC-CARD-013 — dueDate avec décalage +01:00 (exemple de la spec) : même instant, écrit en UTC")
  void offsetIsConvertedToUtc() {
    Response r = due(CARD, "\"2026-12-01T17:00:00+01:00\"");
    assertStatus(r, 200);
    assertAtom(json(r).get("dueDate"), "2026-12-01T16:00:00+00:00");
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2026-12-01 16:00:00");
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — heure d'été : 2026-07-01T16:00:00.000Z → 16:00 UTC, relu …T16:00:00+00:00 (pas de glissement de deux heures)")
  void summerInstantIsKept() {
    Response r = due(CARD, "\"2026-07-01T16:00:00.000Z\"");
    assertStatus(r, 200);
    assertAtom(json(r).get("dueDate"), "2026-07-01T16:00:00+00:00");
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2026-07-01 16:00:00");
    assertAtom(json(t2.getCard(owner(), CARD)).get("dueDate"), "2026-07-01T16:00:00+00:00");
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    "2026-12-01T16:00:00.000Z, 2026-12-01 16:00:00",
    "2026-07-01T15:00:00Z, 2026-07-01 15:00:00",
    "2026-03-29T01:30:00Z, 2026-03-29 01:30:00",
    "2026-03-29T02:30:00Z, 2026-03-29 02:30:00",
    "2026-10-25T00:30:00Z, 2026-10-25 00:30:00",
    "2026-10-25T01:30:00Z, 2026-10-25 01:30:00",
    "2026-10-25T03:00:00+02:00, 2026-10-25 01:00:00",
    "2026-12-31T23:59:59Z, 2026-12-31 23:59:59",
    "2027-01-01T00:00:00+01:00, 2026-12-31 23:00:00",
    "2028-02-29T12:00:00Z, 2028-02-29 12:00:00",
    "1999-12-31T23:00:00Z, 1999-12-31 23:00:00"
  })
  @DisplayName(
      "SC-CARD-042 — aller-retour sur les changements d'heure de Paris : l'instant écrit est l'instant relu, à la seconde")
  void roundTrip(String sent, String storedUtcWall) {
    Response r = due(CARD, "\"" + sent + "\"");
    assertStatus(r, 200);
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo(storedUtcWall);
    String atom = storedUtcWall.replace(' ', 'T') + "+00:00";
    assertAtom(json(r).get("dueDate"), atom);
    assertAtom(json(t2.getCard(owner(), CARD)).get("dueDate"), atom);
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — échéances écrites par Symfony relues comme UTC ; modifier un autre champ ne les réécrit ni ne les décale")
  void existingDueDateIsNeverShifted() {
    assertAtom(dueOf(T2Fixture.F_DUE_WINTER), T2Fixture.DUE_WINTER_ATOM);
    assertAtom(dueOf(T2Fixture.F_DUE_SUMMER), T2Fixture.DUE_SUMMER_ATOM);
    long before = LotBCards.lastActivityId();
    assertStatus(t2.updateCard(owner(), T2Fixture.F_DUE_WINTER, body("title", "Titre seul")), 200);
    assertStatus(t2.updateCard(owner(), T2Fixture.F_DUE_SUMMER, body("priority", "high")), 200);
    assertThat(LotBCards.dueRaw(T2Fixture.F_DUE_WINTER)).isEqualTo(T2Fixture.DUE_WINTER_WALL);
    assertThat(LotBCards.dueRaw(T2Fixture.F_DUE_SUMMER)).isEqualTo(T2Fixture.DUE_SUMMER_WALL);
    assertThat(LotBCards.typesSince(before, T2Fixture.F_DUE_WINTER)).containsExactly("renamed");
    assertThat(LotBCards.typesSince(before, T2Fixture.F_DUE_SUMMER)).containsExactly("priority");
    assertAtom(dueOf(T2Fixture.F_DUE_WINTER), T2Fixture.DUE_WINTER_ATOM);
  }

  private JsonNode dueOf(int cardId) {
    Response r = t2.getCard(owner(), cardId);
    assertStatus(r, 200);
    return json(r).get("dueDate");
  }

  @Test
  @DisplayName(
      "SC-CARD-013 — dueDate sans heure (2026-12-01) : minuit UTC ; fraction de seconde ignorée, jamais arrondie")
  void dateOnlyAndFraction() {
    assertStatus(due(CARD, "\"2026-12-01\""), 200);
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2026-12-01 00:00:00");
    assertStatus(due(CARD, "\"2026-12-01T16:00:00.999Z\""), 200);
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2026-12-01 16:00:00");
    assertStatus(due(CARD, "\"2026-12-01T16:00\""), 200);
    assertThat(LotBCards.dueRaw(CARD)).as("sans zone : UTC").isEqualTo("2026-12-01 16:00:00");
  }

  // ------------------------------------------------------------------ SC-CARD-013 : retrait,
  // répétition

  @ParameterizedTest(name = "dueDate = {0}")
  @ValueSource(strings = {"null", "\"\"", "\"0\"", "0", "false", "0.0", "[]", "{}"})
  @DisplayName(
      "SC-CARD-013 — échéance retirée par une valeur « falsy » : due_removed sans donnée, aucune notification")
  void falsyValueRemovesTheDueDate(String raw) {
    long before = LotBCards.lastActivityId();
    Response r = due(T2Fixture.F_DUE_WINTER, raw);
    assertStatus(r, 200);
    assertThat(json(r).get("dueDate").isNull()).isTrue();
    assertThat(LotBCards.dueRaw(T2Fixture.F_DUE_WINTER)).isNull();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, T2Fixture.F_DUE_WINTER);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "due_removed", "[]", 1);
    assertThat(outbox()).as("retrait : jamais de notification").isEmpty();
  }

  @Test
  @DisplayName("SC-CARD-013 — retirer une échéance absente : aucune entrée, aucune écriture")
  void removingNothingWritesNothing() {
    assertNoWrites(() -> {
      assertStatus(due(CARD, "null"), 200);
      assertStatus(due(CARD, "\"\""), 200);
    });
  }

  @Test
  @DisplayName(
      "SC-CARD-013 — même instant renvoyé : aucune activité et, selon E32, aucune nouvelle notification ; autre instant : due_set et nouvelle notification")
  void sameInstantWritesNothingAndNotNotifies() {
    assertStatus(due(ASSIGNED, "\"2026-12-01T16:00:00.000Z\""), 200);
    assertThat(cardDueMessages()).isEqualTo(1);
    long before = LotBCards.lastActivityId();
    long outboxBefore = T2Sql.outboxCount();
    assertStatus(due(ASSIGNED, "\"2026-12-01T16:00:00.000Z\""), 200);
    assertStatus(due(ASSIGNED, "\"2026-12-01T17:00:00+01:00\""), 200);
    assertStatus(due(ASSIGNED, "\"2026-12-01T16:00:00.900Z\""), 200);
    assertThat(LotBCards.activitiesSince(before, ASSIGNED)).as("même instant : rien").isEmpty();
    assertThat(T2Sql.outboxCount()).as("E32 : pas de notification").isEqualTo(outboxBefore);
    assertStatus(due(ASSIGNED, "\"2026-12-01T16:00:01.000Z\""), 200);
    assertThat(LotBCards.typesSince(before, ASSIGNED)).containsExactly("due_set");
    assertThat(cardDueMessages()).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-CARD-013 — échéance dans le passé ou lointaine : acceptée (aucune règle métier), journalisée")
  void pastAndFarDatesAreAccepted() {
    assertStatus(due(CARD, "\"2020-01-01T00:00:00Z\""), 200);
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2020-01-01 00:00:00");
    assertStatus(due(CARD, "\"2099-12-31T23:59:59Z\""), 200);
    assertThat(LotBCards.dueRaw(CARD)).isEqualTo("2099-12-31 23:59:59");
  }

  // ------------------------------------------------------------------ SC-CARD-014 : date invalide

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "\"pas-une-date\"",
        "\"2026-13-45\"",
        "\"2026-02-30\"",
        "\"tomorrow\"",
        "\"12/01/2026\"",
        "\"2026-12-01T25:00:00Z\"",
        "\"2026-12-01T16:00:00+25:00\"",
        "\"2026-12-01 16:00:00\"",
        "\"@1700000000\"",
        "\"0.0\"",
        "\" \"",
        "1",
        "1700000000",
        "1.5",
        "true",
        "[\"2026-12-01\"]",
        "{\"a\":1}"
      })
  @DisplayName(
      "SC-CARD-014 — dueDate invalide → 400 « Date invalide. » (E8), jamais 500, aucune modification ni notification")
  void invalidDateIsRefused(String raw) {
    assertNoWrites(() -> assertError(due(ASSIGNED, raw), 400, "Date invalide."));
  }

  @Test
  @DisplayName(
      "SC-CARD-014 — date invalide dans un PATCH à plusieurs champs : aucune donnée partiellement modifiée (titre, priorité, étiquettes, achèvement intacts)")
  void invalidDateAbortsTheWholeRequest() {
    JsonNode before = json(t2.getCard(owner(), ASSIGNED));
    long activitiesBefore = LotBCards.lastActivityId();
    assertNoWrites(() ->
        assertError(
            t2.updateCard(
                owner(),
                ASSIGNED,
                "{\"title\":\"Nouveau\",\"description\":\"<p>x</p>\",\"dueDate\":\"pas-une-date\","
                    + "\"completed\":true,\"priority\":\"urgent\",\"labelIds\":[2402],\"cover\":\"#fff\"}"),
            400,
            "Date invalide."));
    assertThat(json(t2.getCard(owner(), ASSIGNED))).isEqualTo(before);
    assertThat(LotBCards.activitiesSince(activitiesBefore, ASSIGNED)).isEmpty();
  }

  // ------------------------------------------------------------------ SC-CARD-042 : filtre overdue

  @Test
  @DisplayName(
      "SC-CARD-042 — filtre overdue exact à la minute (UTC, horloge injectée) : échéance dans 30 min non en retard, puis en retard 31 minutes plus tard")
  void overdueFilterIsExactToTheMinute() {
    Response set = due(CARD, "\"2026-11-27T10:30:00.000Z\"");
    assertStatus(set, 200);
    assertThat(overdueIds()).as("10:30 UTC est dans le futur à 10:00 UTC").doesNotContain(CARD);
    assertThat(dueDayIds()).as("filtre day : maintenant ≤ échéance < +1 j").contains(CARD);
    CLOCK.advance(Duration.ofMinutes(29));
    assertThat(overdueIds()).as("10:29 : pas encore").doesNotContain(CARD);
    CLOCK.advance(Duration.ofMinutes(1));
    assertThat(overdueIds()).as("10:30 pile : échéance < maintenant est faux").doesNotContain(CARD);
    CLOCK.advance(Duration.ofSeconds(1));
    assertThat(overdueIds()).as("10:30:01 : en retard").contains(CARD);
    assertThat(dueDayIds()).doesNotContain(CARD);
  }

  private List<Integer> overdueIds() {
    Response r = t2.listCards(owner(), T2Fixture.LIST_TODO, params("due", "overdue"));
    assertStatus(r, 200);
    return LotBCards.idsOf(json(r).get("items"));
  }

  private List<Integer> dueDayIds() {
    Response r = t2.listCards(owner(), T2Fixture.LIST_TODO, params("due", "day"));
    assertStatus(r, 200);
    return LotBCards.idsOf(json(r).get("items"));
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — l'échéance de la fixture écrite par Symfony (hiver) est jugée avec maintenant en UTC par le filtre")
  void symfonyWrittenDueDateIsJudgedInUtc() {
    // 3037 : 2026-07-01 15:00:00 (UTC) = en retard à 2026-11-27 ; 3036 : 2026-12-01 16:00:00 = pas
    // en retard
    Response r = t2.listCards(owner(), T2Fixture.LIST_FILTERS, params("due", "overdue"));
    assertStatus(r, 200);
    List<Integer> overdue = LotBCards.idsOf(json(r).get("items"));
    assertThat(overdue).contains(T2Fixture.F_DUE_SUMMER).doesNotContain(T2Fixture.F_DUE_WINTER);
    BoardDatabase.rootExecute(
        "UPDATE taskora.card SET due_date = '2026-11-27 10:30:00' WHERE id = ?",
        T2Fixture.F_DUE_WINTER);
    assertThat(
            LotBCards.idsOf(
                json(t2.listCards(owner(), T2Fixture.LIST_FILTERS, params("due", "overdue")))
                    .get("items")))
        .as(
            "10:30 UTC n'est pas en retard à 10:00 UTC (un jugement en heure de Paris le dirait en retard)")
        .doesNotContain(T2Fixture.F_DUE_WINTER);
  }
}
