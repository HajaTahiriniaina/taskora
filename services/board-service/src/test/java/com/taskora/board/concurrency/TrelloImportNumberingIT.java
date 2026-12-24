package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-IMPORT-002, 046 — après l'import (248 {@code idShort}, une carte sans numéro = 249), la
 * numérotation continue. La création « par Symfony » est rejouée par sa requête de numérotation
 * (R6) ; la preuve avec Symfony réel relève des passes compat.
 */
@Tag("concurrency")
class TrelloImportNumberingIT extends ImportApiTestBase {

  @Test
  @DisplayName(
      "SC-IMPORT-002 — card_seq = 249, plus grand numéro attribué : nextCardNumber 250 (Q-T1-5), aucun doublon")
  void sequenceAfterImport() {
    int board = created(apply(key(), ImportCommands.frozen("numbering-248")));
    assertThat(count("SELECT card_seq FROM taskora.board WHERE id = ?", board)).isEqualTo(249);
    assertThat(count("SELECT MAX(number) FROM taskora.card WHERE board_id = ?", board))
        .isEqualTo(249);
    assertThat(count("SELECT COUNT(DISTINCT number) FROM taskora.card WHERE board_id = ?", board))
        .isEqualTo(249);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-046 — 10 cartes en parallèle par board puis une « par Symfony » : numéros 250 à 260, card_seq 260, aucun doublon")
  void numberingContinues() throws Exception {
    int board = created(apply(key(), ImportCommands.frozen("numbering-248")));
    int list = (int) count("SELECT id FROM taskora.board_list WHERE board_id = ?", board);
    List<Callable<RawResponse>> tasks = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      String body = "{\"title\":\"Après " + i + "\"}";
      tasks.add(() -> raw("POST", alice(), "/api/lists/" + list + "/cards", body));
    }
    List<RawResponse> results = ConcurrentRequests.together(tasks);
    assertThat(results).extracting(RawResponse::status).containsOnly(201);
    assertThat(results.stream().map(r -> json(r.body()).get("number").asInt()).sorted().toList())
        .isEqualTo(IntStream.rangeClosed(250, 259).boxed().toList());

    try (var c = BoardDatabase.rootConnection();
        var s = c.createStatement()) {
      s.execute(
          "UPDATE taskora.board SET card_seq = LAST_INSERT_ID(card_seq + 1) WHERE id = " + board);
      try (var rs = s.executeQuery("SELECT LAST_INSERT_ID()")) {
        rs.next();
        assertThat(rs.getInt(1)).isEqualTo(260);
      }
    }
  }
}
