package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-TRASH-014 — purge d'un gros tableau (9 000 cartes, 9 000 pièces jointes) en une seule
 * transaction : tout disparaît, un seul événement {@code BoardPurged} compte les éléments, les clés
 * sont publiées dans l'ordre des pièces jointes en messages de 5 000 clés au plus, le tout dans un
 * délai raisonnable.
 */
@Tag("volume")
class LargeBoardPurgeIT extends T5ApiTestBase {
  private static final int CARDS = 9_000;

  @Test
  @DisplayName(
      "SC-TRASH-014 — un tableau de 9 000 cartes et 9 000 pièces jointes est purgé en une transaction, avec 2 messages de clés ordonnés")
  void purgesLargeBoard() {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
            + " priority, created_at, list_id, created_by_id, number, board_id,"
            + " cover_attachment_id, archived_at, deleted_at, deleted_by_id)"
            + " SELECT 70000 + seq, 'volume', NULL, 100 + seq, NULL, 0, NULL, 'none',"
            + " '2026-11-02 10:00:00', 52204, 1, 100 + seq, 52103, NULL, NULL, NULL, NULL"
            + " FROM seq_1_to_"
            + CARDS);
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
            + " card_id, uploader_id, comment_id, thumb_key, preview_key)"
            + " SELECT 80000 + seq, 'v.bin', CONCAT('2026/12/', LPAD(LOWER(HEX(seq)), 32, '0'), '.png'),"
            + " 'image/png', 10, '2026-11-02 10:00:00', 70000 + seq, 1, NULL, NULL, NULL"
            + " FROM seq_1_to_"
            + CARDS);
    List<String> expected =
        query(
                "SELECT a.storage_key FROM taskora.attachment a JOIN taskora.card c"
                    + " ON c.id = a.card_id WHERE c.board_id = 52103 ORDER BY a.id")
            .stream()
            .map(r -> String.valueOf(r.get("storage_key")))
            .toList();
    assertThat(expected).hasSize(CARDS + 2);

    assertTimeoutPreemptively(
        Duration.ofMinutes(2),
        () -> assertStatus(t5.purgeBoard(alice(), T5Fixture.BOARD_TRASHED), 204));

    assertThat(exists("board", T5Fixture.BOARD_TRASHED)).isFalse();
    assertThat(cardsOf(T5Fixture.BOARD_TRASHED)).isZero();
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE id > 80000")).isZero();
    List<Map<String, Object>> messages = storageMessages();
    assertThat(messages).hasSize(2);
    assertThat(storageKeys()).containsExactlyElementsOf(expected);
    assertThat(payload(messages.getFirst()).get("keys")).hasSize(5_000);
    assertThat(payload(messages.get(1)).get("keys")).hasSize(CARDS + 2 - 5_000);
    List<Map<String, Object>> events = heldEvents("BoardPurged");
    assertThat(events).hasSize(1);
    JsonNode p = payload(events.getFirst());
    assertThat(p.get("cardCount").asInt()).isEqualTo(CARDS + 2);
    assertThat(p.get("listCount").asInt()).isEqualTo(1);
  }
}
