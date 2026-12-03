package com.taskora.board.api;

import static com.taskora.board.support.T2Requests.body;
import static com.taskora.board.support.T2Requests.params;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotBCards;
import com.taskora.board.support.LotBThumbnailStub;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-015 (terminer et rouvrir), SC-CARD-016 (priorité), SC-CARD-017 (couverture couleur,
 * exclusivité couleur / image), SC-ACTIVITY-001 (journal d'un PATCH multi-champs : entrées exactes,
 * requête en erreur = aucune entrée) et SC-ACTIVITY-002 (couverture : entrées exclusives). La
 * couverture image (miniature) est dans {@code CoverImageIT}.
 */
class CardFieldsIT extends T2ApiTestBase {
  private static final int CARD = T2Fixture.CARD_C; // 3003
  private static final String BAD_COMPLETED = "Le champ \"completed\" doit être un booléen.";

  private Response patch(int cardId, String rawBody) {
    return t2.updateCard(owner(), cardId, rawBody);
  }

  // ------------------------------------------------------------------ SC-CARD-015

  @Test
  @DisplayName(
      "SC-CARD-015 — {completed:true} puis {completed:false} : activités « completed » puis « reopened » (sans donnée), état reflété par le filtre de statut")
  void completeAndReopen() {
    long before = LotBCards.lastActivityId();
    Response done = patch(CARD, "{\"completed\":true}");
    assertStatus(done, 200);
    assertThat(json(done).get("completed").asBoolean()).isTrue();
    assertThat(BoardDatabase.count("SELECT completed FROM taskora.card WHERE id = ?", CARD))
        .isEqualTo(1);
    assertThat(statusIds("done")).contains(CARD);
    assertThat(statusIds("open")).doesNotContain(CARD);

    Response reopened = patch(CARD, "{\"completed\":false}");
    assertStatus(reopened, 200);
    assertThat(json(reopened).get("completed").asBoolean()).isFalse();
    assertThat(statusIds("done")).doesNotContain(CARD);
    assertThat(statusIds("open")).contains(CARD);

    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(2);
    LotBCards.assertEntry(entries.getFirst(), "completed", "[]", 1);
    LotBCards.assertEntry(entries.get(1), "reopened", "[]", 1);
  }

  private List<Integer> statusIds(String status) {
    Response r = t2.listCards(owner(), T2Fixture.LIST_TODO, params("status", status));
    assertStatus(r, 200);
    return LotBCards.idsOf(json(r).get("items"));
  }

  @Test
  @DisplayName("SC-CARD-015 — même état renvoyé : aucune activité, aucune écriture")
  void sameStateWritesNothing() {
    assertNoWrites(() -> {
      assertStatus(patch(CARD, "{\"completed\":false}"), 200);
      assertStatus(patch(T2Fixture.F_GLOBEX_BLOCKING, "{\"completed\":true}"), 200);
    });
  }

  @ParameterizedTest(name = "completed = {0}")
  @ValueSource(
      strings = {"\"false\"", "\"true\"", "\"\"", "0", "1", "null", "[]", "{}", "[true]", "1.0"})
  @DisplayName(
      "SC-CARD-015 — completed qui n'est pas un booléen JSON → 400 « Le champ \"completed\" doit être un booléen. » (E23), aucune écriture")
  void completedMustBeABoolean(String raw) {
    assertNoWrites(
        () -> assertError(patch(CARD, "{\"completed\":" + raw + "}"), 400, BAD_COMPLETED));
  }

  // ------------------------------------------------------------------ SC-CARD-016

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"none", "low", "medium", "high", "urgent"})
  @DisplayName(
      "SC-CARD-016 — chacune des cinq priorités est acceptée ; changer de priorité écrit « priority {to} », la renvoyer ne écrit rien")
  void priorityValues(String priority) {
    Response r = patch(CARD, body("priority", priority));
    assertStatus(r, 200);
    assertThat(json(r).get("priority").asString()).isEqualTo(priority);
    assertThat(BoardDatabase.scalar("SELECT priority FROM taskora.card WHERE id = ?", CARD))
        .isEqualTo(priority);
    long before = LotBCards.lastActivityId();
    assertStatus(patch(CARD, body("priority", priority)), 200);
    assertThat(LotBCards.activitiesSince(before, CARD)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-CARD-016 — {priority:\"urgent\"} : priorité enregistrée, activité « priority {to:\"urgent\"} »")
  void urgentPriorityIsJournalised() {
    long before = LotBCards.lastActivityId();
    assertStatus(patch(CARD, "{\"priority\":\"urgent\"}"), 200);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "priority", "{\"to\":\"urgent\"}", 1);
  }

  @ParameterizedTest(name = "priority = {0}")
  @ValueSource(
      strings = {
        "\"critique\"",
        "\"URGENT\"",
        "\" urgent\"",
        "\"urgent \"",
        "\"\"",
        "null",
        "1",
        "true",
        "[\"low\"]",
        "{\"a\":\"low\"}"
      })
  @DisplayName(
      "SC-CARD-016 — priorité hors liste, comparaison stricte (casse, blancs, type) → 400 « Priorité invalide. », aucune écriture")
  void invalidPriority(String raw) {
    assertNoWrites(
        () -> assertError(patch(CARD, "{\"priority\":" + raw + "}"), 400, "Priorité invalide."));
  }

  // ------------------------------------------------------------------ SC-CARD-017 /
  // SC-ACTIVITY-002

  @Test
  @DisplayName(
      "SC-CARD-017 — couleur sur une carte à image de couverture : la couleur remplace l'image (coverAttachmentId = null, coverImage = null), une seule entrée « cover_set {color} »")
  void colourReplacesTheImage() {
    long before = LotBCards.lastActivityId();
    Response r = patch(T2Fixture.CARD_DETAIL, "{\"cover\":\"#ec4899\"}");
    assertStatus(r, 200);
    JsonNode card = json(r);
    assertThat(card.get("cover").asString()).isEqualTo("#ec4899");
    assertThat(card.get("coverAttachmentId").isNull()).isTrue();
    assertThat(card.get("coverImage").isNull()).isTrue();
    assertThat(BoardDatabase.scalar("SELECT cover_attachment_id FROM taskora.card WHERE id = 3001"))
        .isNull();
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, T2Fixture.CARD_DETAIL);
    assertThat(entries).hasSize(1);
    LotBCards.assertEntry(entries.getFirst(), "cover_set", "{\"color\":\"#ec4899\"}", 1);
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.attachment WHERE id = 5001"))
        .as("la pièce jointe elle-même n'est pas supprimée")
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-017 — {cover:null} sur une image : une seule entrée « cover_removed » sans donnée ; sur une couleur : « cover_removed » avec {color:null}")
  void coverRemoved() {
    long before = LotBCards.lastActivityId();
    Response r = patch(T2Fixture.CARD_DETAIL, "{\"cover\":null}");
    assertStatus(r, 200);
    assertThat(json(r).get("coverAttachmentId").isNull()).isTrue();
    List<Map<String, Object>> image = LotBCards.activitiesSince(before, T2Fixture.CARD_DETAIL);
    assertThat(image).hasSize(1);
    LotBCards.assertEntry(image.getFirst(), "cover_removed", "[]", 1);

    long second = LotBCards.lastActivityId();
    assertStatus(patch(T2Fixture.CARD_B, "{\"cover\":null}"), 200);
    List<Map<String, Object>> colour = LotBCards.activitiesSince(second, T2Fixture.CARD_B);
    assertThat(colour).hasSize(1);
    LotBCards.assertEntry(colour.getFirst(), "cover_removed", "{\"color\":null}", 1);
    assertThat(BoardDatabase.scalar("SELECT cover FROM taskora.card WHERE id = 3002")).isNull();
  }

  @ParameterizedTest(name = "cover = {0}")
  @ValueSource(strings = {"\"\"", "\"0\"", "null"})
  @DisplayName("SC-CARD-017 — cover « falsy » (\"\", \"0\", null) → couverture retirée (null)")
  void falsyCoverIsNull(String raw) {
    Response r = patch(T2Fixture.CARD_B, "{\"cover\":" + raw + "}");
    assertStatus(r, 200);
    assertThat(json(r).get("cover").isNull()).isTrue();
    assertThat(BoardDatabase.scalar("SELECT cover FROM taskora.card WHERE id = 3002")).isNull();
  }

  @Test
  @DisplayName(
      "SC-CARD-017 — couleur changée → « cover_set {color} » ; même couleur → rien ; posée sur une carte sans couverture → « cover_set {color} »")
  void colourTransitions() {
    long before = LotBCards.lastActivityId();
    assertStatus(patch(T2Fixture.CARD_B, "{\"cover\":\"#ec4899\"}"), 200);
    assertStatus(patch(T2Fixture.CARD_B, "{\"cover\":\"#ec4899\"}"), 200);
    assertStatus(patch(CARD, "{\"cover\":\"#0ea5e9\"}"), 200);
    List<Map<String, Object>> b = LotBCards.activitiesSince(before, T2Fixture.CARD_B);
    assertThat(b).hasSize(1);
    LotBCards.assertEntry(b.getFirst(), "cover_set", "{\"color\":\"#ec4899\"}", 1);
    List<Map<String, Object>> c = LotBCards.activitiesSince(before, CARD);
    assertThat(c).hasSize(1);
    LotBCards.assertEntry(c.getFirst(), "cover_set", "{\"color\":\"#0ea5e9\"}", 1);
  }

  @Test
  @DisplayName(
      "SC-CARD-017 — couleur de 20 caractères acceptée (points de code), de 21 refusée « Couleur invalide. »")
  void coverLengthLimit() {
    assertStatus(patch(CARD, body("cover", "é".repeat(20))), 200);
    assertThat(BoardDatabase.scalar("SELECT cover FROM taskora.card WHERE id = ?", CARD))
        .isEqualTo("é".repeat(20));
    assertNoWrites(
        () -> assertError(patch(CARD, body("cover", "é".repeat(21))), 400, "Couleur invalide."));
    assertNoWrites(
        () -> assertError(patch(CARD, body("cover", "#".repeat(21))), 400, "Couleur invalide."));
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-002 — carte à couleur de couverture : image choisie puis couverture retirée = une seule entrée par étape (cover_set {image}, cover_removed), jamais couleur + image")
  void coverEntriesAreExclusive() {
    // 3002 porte la couleur #6366f1 et possède l'image 5005 (avec miniature déjà connue de Symfony)
    LotBThumbnailStub.answerKey(5005, "t2/thumb/autre-carte.png", 0);
    long before = LotBCards.lastActivityId();
    assertStatus(patch(T2Fixture.CARD_B, "{\"coverAttachmentId\":5005}"), 200);
    assertStatus(patch(T2Fixture.CARD_B, "{\"coverAttachmentId\":null}"), 200);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, T2Fixture.CARD_B);
    assertThat(entries).hasSize(2);
    LotBCards.assertEntry(entries.getFirst(), "cover_set", "{\"image\":\"autre-carte.png\"}", 1);
    LotBCards.assertEntry(entries.get(1), "cover_removed", "[]", 1);
  }

  // ------------------------------------------------------------------ SC-ACTIVITY-001 (côté API)

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — un PATCH (titre, échéance, priorité, deux étiquettes) : 5 entrées exactes dans l'ordre renamed, due_set, priority, label_added ×2 ; acteur et instant de Paris")
  void oneRequestFiveEntries() {
    long before = LotBCards.lastActivityId();
    Response r =
        patch(
            CARD,
            "{\"title\":\"Titre T2-C\",\"dueDate\":\"2026-12-01T16:00:00.000Z\",\"priority\":\"high\","
                + "\"labelIds\":[2402,2403]}");
    assertStatus(r, 200);
    List<Map<String, Object>> entries = LotBCards.activitiesSince(before, CARD);
    assertThat(entries).hasSize(5);
    LotBCards.assertEntry(
        entries.getFirst(), "renamed", "{\"from\":\"Carte T2-C\",\"to\":\"Titre T2-C\"}", 1);
    LotBCards.assertEntry(entries.get(1), "due_set", "{\"due\":\"2026-12-01T16:00:00+00:00\"}", 1);
    LotBCards.assertEntry(entries.get(2), "priority", "{\"to\":\"high\"}", 1);
    LotBCards.assertEntry(
        entries.get(3), "label_added", "{\"name\":\"paiement\",\"color\":\"#f97316\"}", 1);
    LotBCards.assertEntry(
        entries.get(4), "label_added", "{\"name\":\"Bug\",\"color\":\"#6366f1\"}", 1);
    JsonNode card = json(r);
    assertThat(card.get("title").asString()).isEqualTo("Titre T2-C");
    assertThat(card.get("priority").asString()).isEqualTo("high");
    assertThat(LotBCards.ints(card.get("labelIds"))).containsExactly(2402, 2403);
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — tous les champs modifiables d'un coup : une entrée par changement, aucune pour les valeurs identiques")
  void everyFieldAtOnce() {
    long before = LotBCards.lastActivityId();
    Response r =
        patch(
            T2Fixture.CARD_B,
            "{\"title\":\"Carte T2-B\",\"description\":\"Markdown **hérité**\",\"completed\":false,"
                + "\"priority\":\"low\",\"cover\":\"#6366f1\",\"labelIds\":[]}");
    assertStatus(r, 200);
    assertThat(LotBCards.activitiesSince(before, T2Fixture.CARD_B))
        .as("toutes les valeurs sont identiques à l'état actuel")
        .isEmpty();
    assertStatus(
        patch(
            T2Fixture.CARD_B,
            "{\"title\":\"Autre\",\"description\":\"<p>Neuf</p>\",\"completed\":true,"
                + "\"priority\":\"medium\",\"cover\":\"#111111\",\"labelIds\":[2401]}"),
        200);
    assertThat(LotBCards.typesSince(before, T2Fixture.CARD_B))
        .containsExactly(
            "renamed", "description", "completed", "cover_set", "priority", "label_added");
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — requête en erreur : aucune entrée d'historique, aucune modification")
  void failedRequestWritesNoEntry() {
    long before = LotBCards.lastActivityId();
    assertNoWrites(() -> {
      assertError(
          patch(CARD, "{\"title\":\"X\",\"priority\":\"critique\"}"), 400, "Priorité invalide.");
      assertError(patch(CARD, "{\"title\":\"X\",\"completed\":\"oui\"}"), 400, BAD_COMPLETED);
      assertError(
          patch(CARD, "{\"title\":\"\",\"priority\":\"high\"}"),
          400,
          "Le champ \"title\" est obligatoire.");
    });
    assertThat(LotBCards.lastActivityId()).isEqualTo(before);
    assertThat(LotBCards.titleRaw(CARD)).isEqualTo("Carte T2-C");
  }

  @Test
  @DisplayName(
      "SC-ACTIVITY-001 — l'historique est écrit avec l'horloge injectée, en heure de Paris, y compris à une autre date (été)")
  void activityUsesTheInjectedClockInParisTime() {
    CLOCK.set(java.time.Instant.parse("2026-07-14T07:15:30Z"));
    long before = LotBCards.lastActivityId();
    assertStatus(patch(CARD, "{\"priority\":\"low\"}"), 200);
    LotBCards.assertEntry(
        LotBCards.activitiesSince(before, CARD).getFirst(),
        "priority",
        "{\"to\":\"low\"}",
        1,
        "2026-07-14 09:15:30");
  }
}
