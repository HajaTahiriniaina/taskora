package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-018 — clés de stockage d'une purge, de bout en bout : exclusion de NULL, '' et '0',
 * déduplication, ordre (pièce jointe puis original, miniature, aperçu), découpage en messages de 5
 * 000 clés au plus, chacun avec son propre {@code eventId} ; charge = {@code eventId} et {@code
 * keys} seulement (contrat), tableau dans {@code aggregate_id}.
 */
class PurgeKeysIT extends T5ApiTestBase {

  /** {@code n} pièces jointes à clé distincte sur la carte à purger (ids 70001…). */
  private static void addAttachments(int n) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
            + " card_id, uploader_id, comment_id, thumb_key, preview_key)"
            + " SELECT 70000 + seq, 'f.bin', CONCAT('2026/12/', LPAD(LOWER(HEX(seq)), 32, '0'), '.png'),"
            + " 'image/png', 10, '2026-11-02 10:00:00', 52301, 1, NULL, NULL, NULL FROM seq_1_to_"
            + n);
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — la carte du jeu : originaux, miniature, aperçu, doublon et '' dédupliqués ou exclus, ordre par pièce jointe")
  void fixtureKeysInOrder() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(storageKeys()).containsExactlyElementsOf(T5Fixture.KEYS_OF_TRASHED_CARD);
  }

  @Test
  @DisplayName("SC-TRASH-018 — 5 000 clés tiennent en un seul message")
  void exactlyOneMessageAtLimit() {
    // le jeu a déjà 5 clés distinctes sur la carte : 4 995 ajoutées donnent 5 000
    addAttachments(4_995);
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(storageMessages()).hasSize(1);
    assertThat(storageKeys()).hasSize(5_000);
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — 5 001 clés : deux messages (5 000 puis 1), eventId distincts, ordre conservé, aucune clé perdue ni répétée")
  void splitInTwoMessages() {
    addAttachments(4_996);
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    List<Map<String, Object>> messages = storageMessages();
    assertThat(messages).hasSize(2);
    JsonNode first = payload(messages.getFirst());
    JsonNode second = payload(messages.get(1));
    assertThat(first.get("keys")).hasSize(5_000);
    assertThat(second.get("keys")).hasSize(1);
    assertThat(first.get("eventId").asText()).isNotEqualTo(second.get("eventId").asText());
    assertThat(String.valueOf(messages.getFirst().get("event_id")))
        .isEqualTo(first.get("eventId").asText());
    assertThat(first.propertyNames()).containsExactlyInAnyOrder("eventId", "keys");
    assertThat(second.propertyNames()).containsExactlyInAnyOrder("eventId", "keys");
    messages.forEach(
        m -> assertThat(((Number) m.get("aggregate_id")).intValue()).isEqualTo(T5Fixture.BOARD));
    List<String> keys = storageKeys();
    assertThat(keys).hasSize(5_001);
    assertThat(new HashSet<>(keys)).as("aucune clé répétée").hasSize(5_001);
    assertThat(keys.subList(0, 5)).containsExactlyElementsOf(T5Fixture.KEYS_OF_TRASHED_CARD);
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE id > 70000"))
        .as("pièces jointes supprimées avec la carte")
        .isZero();
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — chaque message est PENDING ou déjà livré, destination symfony-storage, aggregate_id = tableau")
  void messageShape() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    Map<String, Object> m = storageMessages().getFirst();
    assertThat(m.get("type")).isEqualTo("StorageKeysReleased");
    assertThat(m.get("destination")).isEqualTo("symfony-storage");
    assertThat(((Number) m.get("aggregate_id")).intValue()).isEqualTo(T5Fixture.BOARD);
    assertThat(String.valueOf(m.get("status"))).isIn("PENDING", "DELIVERED");
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — une même miniature partagée par deux cartes (V-ATT2) de la même purge de liste n'est publiée qu'une fois")
  void sharedKeyAcrossCardsPublishedOnce() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id, comment_id, thumb_key, preview_key) VALUES (52520, 'dup.png', ?,"
            + " 'image/png', 10, '2026-11-02 10:00:00', 52307, 1, NULL, ?, NULL)",
        T5Fixture.KEY_SHARED_THUMB_OWNER,
        T5Fixture.KEY_LIST_LIVE);
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(storageKeys())
        .containsExactly(
            T5Fixture.KEY_LIST_LIVE,
            T5Fixture.KEY_LIST_ARCHIVED,
            T5Fixture.KEY_LIST_TRASHED,
            T5Fixture.KEY_SHARED_THUMB_OWNER);
  }

  @Test
  @DisplayName(
      "SC-TRASH-018 — la clé d'une carte conservée n'est jamais publiée par la purge d'une autre carte")
  void liveCardKeyNotPublished() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(storageKeys()).doesNotContain(T5Fixture.KEY_LIVE, T5Fixture.KEY_BOARD_B);
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52302")).isOne();
  }
}
