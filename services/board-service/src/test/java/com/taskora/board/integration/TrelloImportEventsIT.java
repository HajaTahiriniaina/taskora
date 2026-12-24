package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-047 — un seul {@code BoardCreated} en {@code HELD}, aucune notification (IF15). */
class TrelloImportEventsIT extends ImportApiTestBase {

  @Test
  @DisplayName(
      "SC-IMPORT-047 — 2 membres rapprochés : une seule ligne d'outbox BoardCreated HELD, aucune notification, rien au rejeu")
  void oneEventOnly() {
    String key = key();
    byte[] body = ImportCommands.frozen("reference");
    int board = created(apply(key, body));

    List<Map<String, Object>> rows = outbox();
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.getFirst();
    assertThat(row.get("type")).isEqualTo("BoardCreated");
    assertThat(row.get("destination")).isEqualTo("broker");
    assertThat(row.get("status")).isEqualTo("HELD");
    JsonNode payload = json(String.valueOf(row.get("payload")));
    assertThat(payload.get("boardId").asInt()).isEqualTo(board);
    assertThat(payload.get("ownerId").asInt()).isEqualTo(1);
    assertThat(payload.get("actorId").asInt()).isEqualTo(1);
    assertThat(count("SELECT COUNT(*) FROM taskora.notification")).isZero();

    assertStatus(apply(key, body), 200);
    assertThat(outbox()).hasSize(1);
  }
}
