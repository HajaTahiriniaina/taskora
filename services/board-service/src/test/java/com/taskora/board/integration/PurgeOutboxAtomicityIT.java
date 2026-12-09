package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-011 — atomicité de la purge : la suppression, les messages {@code StorageKeysReleased}
 * et l'événement {@code *Purged} sont écrits dans la même transaction. Une panne injectée à
 * l'écriture de l'outbox (déclencheur MariaDB, après la suppression et avant la validation) annule
 * tout : la carte, ses pièces jointes et ses liens sont intacts, aucun message n'existe, la réponse
 * est une erreur interne générique.
 */
class PurgeOutboxAtomicityIT extends T5ApiTestBase {

  private static void failOutboxInsert(String type) {
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER board.t5_atomic BEFORE INSERT ON board.outbox_message FOR EACH ROW"
                + " BEGIN IF NEW.type = '"
                + type
                + "' THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne injectée'; END IF;"
                + " END"));
  }

  private static void repair() {
    BoardDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS board.t5_atomic"));
  }

  private void assertCardIntact() {
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52301")).isEqualTo(3);
    assertThat(scalar("SELECT cover_attachment_id FROM taskora.card WHERE id = 52301"))
        .as("couverture non détachée")
        .isEqualTo("52501");
    assertThat(count("SELECT COUNT(*) FROM taskora.comment WHERE card_id = 52301")).isOne();
    assertThat(count("SELECT COUNT(*) FROM taskora.activity WHERE card_id = 52301")).isOne();
    assertThat(outbox()).as("aucun message d'outbox").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-011 — panne à l'écriture du message de clés : 500 générique, carte, pièces jointes et couverture intactes, aucun message")
  void storageMessageFailureRollsBack() {
    failOutboxInsert("StorageKeysReleased");
    try {
      RawResponse r = raw("DELETE", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED, null);
      assertThat(r.status()).isEqualTo(500);
      assertThat(r.body()).contains("Erreur interne du serveur.").doesNotContain("panne injectée");
    } finally {
      repair();
    }
    assertCardIntact();
  }

  @Test
  @DisplayName(
      "SC-TRASH-011 — panne à l'écriture de l'événement CardPurged (messages de clés déjà écrits) : tout est annulé, aucun message de clés ne survit")
  void eventFailureRollsBackKeyMessages() {
    failOutboxInsert("CardPurged");
    try {
      assertThat(
              raw("DELETE", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED, null).status())
          .isEqualTo(500);
    } finally {
      repair();
    }
    assertCardIntact();
  }

  @Test
  @DisplayName(
      "SC-TRASH-011 — même garantie pour un tableau : panne à l'outbox, tableau, listes et cartes intacts")
  void boardPurgeRollsBack() {
    failOutboxInsert("BoardPurged");
    try {
      assertThat(
              raw("DELETE", alice(), "/api/trash/boards/" + T5Fixture.BOARD_TRASHED, null).status())
          .isEqualTo(500);
    } finally {
      repair();
    }
    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isTrue();
    assertThat(cardExists(T5Fixture.CARD_LIVE_IN_TRASHED_BOARD)).isTrue();
    assertThat(cardExists(T5Fixture.CARD_TRASHED_IN_TRASHED_BOARD)).isTrue();
    assertThat(count("SELECT COUNT(*) FROM taskora.board_member WHERE board_id = 52103"))
        .isEqualTo(3);
    assertThat(outbox()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-TRASH-011 — après réparation de la panne, la même requête réussit et écrit messages et événement ensemble")
  void retryAfterRepairSucceeds() {
    failOutboxInsert("StorageKeysReleased");
    try {
      assertThat(
              raw("DELETE", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED, null).status())
          .isEqualTo(500);
    } finally {
      repair();
    }
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
    assertThat(storageMessages()).hasSize(1);
    assertThat(heldEvents("CardPurged")).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-011 — le succès écrit les messages de clés et l'événement dans la même transaction : mêmes occurred_at, aucun message sans événement")
  void successWritesTogether() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(storageMessages()).hasSize(1);
    assertThat(heldEvents("CardPurged")).hasSize(1);
    assertThat(String.valueOf(storageMessages().getFirst().get("occurred_at")))
        .isEqualTo(String.valueOf(heldEvents("CardPurged").getFirst().get("occurred_at")));
  }
}
