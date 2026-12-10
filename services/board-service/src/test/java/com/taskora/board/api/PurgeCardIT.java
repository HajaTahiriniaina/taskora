package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import com.taskora.board.support.Together;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-005 (SC-TRASH-016 pour la concurrence) — {@code DELETE /api/trash/cards/{id}} : ordre
 * des contrôles (B-ADR-17 point 2), 204 sans corps, cascades, couverture détachée, clés de stockage
 * et événement {@code CardPurged} écrits dans la transaction, aucune activité ni notification.
 */
class PurgeCardIT extends T5ApiTestBase {
  private static final String NOT_FOUND = "Ressource introuvable.";
  private static final String NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";
  private static final String BOARD_IN_TRASH = "Ce tableau est dans la corbeille.";
  private static final String FORBIDDEN =
      "Seuls les administrateurs du tableau peuvent supprimer définitivement.";

  private long activities() {
    return count("SELECT COUNT(*) FROM taskora.activity");
  }

  private long notifications() {
    return count("SELECT COUNT(*) FROM taskora.notification");
  }

  // ------------------------------------------------------------------ nominal

  @Test
  @DisplayName(
      "SC-TRASH-005 — l'owner purge une carte de la corbeille : 204 sans corps, carte supprimée")
  void ownerPurges() {
    Response r = t5.purgeCard(alice(), T5Fixture.CARD_TRASHED);
    assertStatus(r, 204);
    assertThat(r.getBody().asString()).isEmpty();
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName("SC-TRASH-005 — un admin purge une carte de la corbeille : 204")
  void adminPurges() {
    assertStatus(t5.purgeCard(bruno(), T5Fixture.CARD_TRASHED), 204);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName("SC-TRASH-005 — un membre simple reçoit 403 et rien n'est supprimé ni écrit")
  void memberForbidden() {
    long attachments = count("SELECT COUNT(*) FROM taskora.attachment");
    assertError(t5.purgeCard(carla(), T5Fixture.CARD_TRASHED), 403, FORBIDDEN);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment")).isEqualTo(attachments);
    assertThat(outbox()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — la carte vivante n'est pas purgeable : 404 « pas dans la corbeille »")
  void liveCardNotPurgeable() {
    assertError(t5.purgeCard(alice(), T5Fixture.CARD_LIVE), 404, NOT_IN_TRASH);
    assertThat(cardExists(T5Fixture.CARD_LIVE)).isTrue();
    assertThat(outbox()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — carte inexistante : 404 « pas dans la corbeille » (E12 ne s'applique qu'aux non-entiers)")
  void missingCard() {
    assertError(t5.purgeCard(alice(), 999999), 404, NOT_IN_TRASH);
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — la carte vivante d'une liste dans la corbeille n'est pas purgeable seule")
  void liveCardOfTrashedListNotPurgeable() {
    assertError(t5.purgeCard(alice(), T5Fixture.CARD_LIVE_IN_TRASHED_LIST), 404, NOT_IN_TRASH);
    assertThat(cardExists(T5Fixture.CARD_LIVE_IN_TRASHED_LIST)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — carte dans la corbeille d'un tableau dans la corbeille : 404 « Ce tableau est dans la corbeille. »")
  void cardOfTrashedBoard() {
    assertError(
        t5.purgeCard(alice(), T5Fixture.CARD_TRASHED_IN_TRASHED_BOARD), 404, BOARD_IN_TRASH);
    assertThat(cardExists(T5Fixture.CARD_TRASHED_IN_TRASHED_BOARD)).isTrue();
  }

  @Test
  @DisplayName("SC-TRASH-005 — carte d'un autre tableau (IDOR) : 404 identique à une carte absente")
  void otherBoardIdor() {
    Response other = t5.purgeCard(alice(), T5Fixture.CARD_B);
    Response missing = t5.purgeCard(alice(), 999999);
    assertError(other, 404, NOT_IN_TRASH);
    assertIndistinguishable(other, missing, "carte d'un autre tableau");
    assertThat(cardExists(T5Fixture.CARD_B)).isTrue();
  }

  @Test
  @DisplayName("SC-TRASH-005 — non-membre : 404 identique, rien supprimé")
  void nonMember() {
    Response r = t5.purgeCard(nadia(), T5Fixture.CARD_TRASHED);
    assertError(r, 404, NOT_IN_TRASH);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
  }

  @ParameterizedTest(name = "[{index}] id {0}")
  @ValueSource(strings = {"abc", "1.5", "1e3", "0x10"})
  @DisplayName("SC-TRASH-005 — E12 : identifiant non entier → 404 « Ressource introuvable. »")
  void nonIntegerId(String id) {
    assertError(t5.purgeCard(alice(), id), 404, NOT_FOUND);
  }

  @Test
  @DisplayName("SC-TRASH-005 — sans jeton : 401, rien supprimé")
  void anonymous() {
    assertStatus(t5.purgeCard(null, T5Fixture.CARD_TRASHED), 401);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — le corps de la requête n'est jamais lu : un corps invalide ne change rien")
  void bodyIgnored() {
    assertStatus(
        api(alice())
            .contentType("application/json")
            .body("{pas du json")
            .delete("/api/trash/cards/" + T5Fixture.CARD_TRASHED),
        204);
  }

  // ------------------------------------------------------------------ cascades et couverture

  @Test
  @DisplayName(
      "SC-TRASH-005 — cascades : pièces jointes, commentaire, tâches, étiquette, valeur, assigné, activité, notification de la carte disparaissent ; la carte vivante reste intacte")
  void cascades() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    for (String table :
        List.of(
            "attachment",
            "comment",
            "checklist_item",
            "custom_field_value",
            "activity",
            "notification")) {
      assertThat(count("SELECT COUNT(*) FROM taskora.`" + table + "` WHERE card_id = ?", 52301))
          .as(table)
          .isZero();
    }
    assertThat(count("SELECT COUNT(*) FROM taskora.card_label WHERE card_id = 52301")).isZero();
    assertThat(count("SELECT COUNT(*) FROM taskora.card_assignee WHERE card_id = 52301")).isZero();
    // la carte vivante et ses lignes ne bougent pas
    assertThat(cardExists(T5Fixture.CARD_LIVE)).isTrue();
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52302")).isOne();
    assertThat(count("SELECT COUNT(*) FROM taskora.activity WHERE card_id = 52302")).isOne();
    assertThat(count("SELECT COUNT(*) FROM taskora.card_label WHERE card_id = 52302")).isOne();
    assertThat(exists("label", 52701)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — la couverture est détachée avant la suppression : aucune erreur de clé étrangère")
  void coverDetached() {
    assertThat(scalar("SELECT cover_attachment_id FROM taskora.card WHERE id = 52301"))
        .isEqualTo("52501");
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
  }

  @Test
  @DisplayName("SC-TRASH-005 — aucune activité ni notification n'est écrite par une purge")
  void noActivityNoNotification() {
    long activities = activities();
    long notifications = notifications();
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    // 52951 et 52961 disparaissent par cascade, rien n'est ajouté : décompte = initial - 1
    assertThat(activities()).isEqualTo(activities - 1);
    assertThat(notifications()).isEqualTo(notifications - 1);
    assertThat(outbox("symfony-notifications")).isEmpty();
  }

  // ------------------------------------------------------------------ outbox

  @Test
  @DisplayName(
      "SC-TRASH-005 — les clés de la carte (originaux, miniature, aperçu, déduplication, '' exclue) sont écrites en un message symfony-storage")
  void keysWritten() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    List<Map<String, Object>> messages = storageMessages();
    assertThat(messages).hasSize(1);
    JsonNode p = payload(messages.getFirst());
    assertThat(storageKeys()).containsExactlyElementsOf(T5Fixture.KEYS_OF_TRASHED_CARD);
    assertThat(p.propertyNames())
        .as("charge = contrat : eventId et keys seulement")
        .containsExactlyInAnyOrder("eventId", "keys");
    assertThat(((Number) messages.getFirst().get("aggregate_id")).intValue())
        .isEqualTo(T5Fixture.BOARD);
    assertThat(p.get("eventId").asText())
        .isEqualTo(String.valueOf(messages.getFirst().get("event_id")));
    assertThat(String.valueOf(messages.getFirst().get("status"))).isIn("PENDING", "DELIVERED");
  }

  @Test
  @DisplayName("SC-TRASH-005 — une carte sans pièce jointe n'écrit aucun message symfony-storage")
  void noKeysNoMessage() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED_NO_FILES), 204);
    assertThat(storageMessages()).isEmpty();
    assertThat(heldEvents("CardPurged")).hasSize(1);
  }

  @Test
  @DisplayName("SC-TRASH-005 — clés '' et '0' exclues : aucun message")
  void emptyKeysExcluded() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_EMPTY_KEYS), 204);
    assertThat(storageMessages()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — événement CardPurged HELD : eventId, version 1, boardId, actorId, cardId, trigger user")
  void cardPurgedEvent() {
    assertStatus(t5.purgeCard(bruno(), T5Fixture.CARD_TRASHED), 204);
    List<Map<String, Object>> events = heldEvents("CardPurged");
    assertThat(events).hasSize(1);
    JsonNode p = payload(events.getFirst());
    assertThat(p.get("type").asText()).isEqualTo("CardPurged");
    assertThat(p.get("version").asInt()).isEqualTo(1);
    assertThat(p.get("eventId").asText())
        .isEqualTo(String.valueOf(events.getFirst().get("event_id")));
    assertThat(p.get("boardId").asInt()).isEqualTo(T5Fixture.BOARD);
    assertThat(p.get("actorId").asInt()).isEqualTo(Fixture.BRUNO);
    assertThat(p.get("cardId").asInt()).isEqualTo(T5Fixture.CARD_TRASHED);
    assertThat(p.get("trigger").asText()).isEqualTo("user");
    assertThat(p.get("occurredAt").asText()).contains("2026-11-27T10:00:00");
    assertThat(String.valueOf(events.getFirst().get("destination"))).isEqualTo("broker");
  }

  @Test
  @DisplayName("SC-TRASH-005 — un refus n'écrit rien : 403, 404 et 401 laissent l'outbox vide")
  void refusalsWriteNothing() {
    assertStatus(t5.purgeCard(carla(), T5Fixture.CARD_TRASHED), 403);
    assertStatus(t5.purgeCard(nadia(), T5Fixture.CARD_TRASHED), 404);
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_LIVE), 404);
    assertStatus(t5.purgeCard(null, T5Fixture.CARD_TRASHED), 401);
    assertThat(outbox()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — la même carte ne peut pas être purgée deux fois : le second appel renvoie 404")
  void secondCallNotFound() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertError(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 404, NOT_IN_TRASH);
    assertThat(heldEvents("CardPurged")).hasSize(1);
  }

  // ------------------------------------------------------------------ concurrence

  @Test
  @Tag("concurrency")
  @DisplayName(
      "SC-TRASH-016 — 10 purges simultanées de la même carte : un seul 204, les autres 404, un seul événement et un seul message de clés")
  void concurrentPurge() throws Exception {
    List<Callable<Integer>> tasks = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      tasks.add(() -> t5.purgeCard(alice(), T5Fixture.CARD_TRASHED).statusCode());
    }
    List<Integer> codes = Together.run(tasks);
    assertThat(codes.stream().filter(c -> c == 204).count()).isOne();
    assertThat(codes.stream().filter(c -> c == 404).count()).isEqualTo(9);
    assertThat(heldEvents("CardPurged")).hasSize(1);
    assertThat(storageMessages()).hasSize(1);
    assertThat(BoardDatabase.count("SELECT COUNT(*) FROM taskora.card WHERE id = 52301")).isZero();
  }
}
