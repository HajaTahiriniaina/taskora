package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotCReads;
import com.taskora.board.support.LotCVolume;
import com.taskora.board.support.LotCVolume.Loaded;
import com.taskora.board.support.LotCVolume.Shape;
import com.taskora.board.support.SqlCounter;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import io.restassured.response.Response;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * SC-MOB-034 — lecture de la copie : nombre de requêtes SQL identique pour une carte et pour 9 000,
 * sous la borne du contrat ; tout est lu dans une seule transaction, donc d'un même instant.
 */
@Import(SqlCounter.class)
class BoardSnapshotReadIT extends T2ApiTestBase {
  private static String path(int board) {
    return "/api/boards/" + board + "/snapshot";
  }

  private List<String> journal(int board) {
    assertStatus(get(owner(), path(board)), 200); // chauffe : premier appel hors mesure
    SqlCounter.reset();
    Response response = get(owner(), path(board));
    List<String> journal = List.copyOf(SqlCounter.journal());
    assertStatus(response, 200);
    return journal;
  }

  private static List<String> queries(List<String> journal) {
    return journal.stream()
        .filter(s -> !List.of(SqlCounter.BEGIN, SqlCounter.COMMIT, SqlCounter.ROLLBACK).contains(s))
        .toList();
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — 1 carte ou 9 000 : mêmes requêtes SQL, sous la borne du contrat, en une transaction")
  void queryCountDoesNotDependOnTheVolume() {
    Loaded one = LotCVolume.load(Shape.one());
    Loaded f1 = LotCVolume.load(Shape.f1());

    List<String> small = journal(one.boardId());
    List<String> big = journal(f1.boardId());

    assertThat(queries(big)).as("mêmes requêtes, mot pour mot").isEqualTo(queries(small));
    assertThat(queries(big)).hasSizeLessThanOrEqualTo(LotCReads.sqlTotalBound("getBoardSnapshot"));
    assertThat(json(get(owner(), path(f1.boardId()))).get("cards")).hasSize(9_000);

    List<String> last = big.subList(big.lastIndexOf(SqlCounter.BEGIN), big.size());
    assertThat(last)
        .as("accès, tableau et cartes dans la dernière transaction")
        .anyMatch(s -> s.contains("FROM board_member"))
        .anyMatch(s -> s.contains("FROM card_label"))
        .anyMatch(s -> s.contains("FROM comment"))
        .anyMatch(s -> s.contains("FROM attachment"))
        .endsWith(SqlCounter.COMMIT);
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — pendant des écritures, la copie montre un seul instant (tableau, cartes, commentaires)")
  void isReadAtOneInstant() throws Exception {
    write(0);
    AtomicBoolean stop = new AtomicBoolean();
    AtomicInteger written = new AtomicInteger();
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<?> writer =
          pool.submit(() -> {
            while (!stop.get()) {
              write(written.incrementAndGet());
            }
          });
      int first = -1;
      int last = -1;
      for (int i = 0; i < 60; i++) {
        JsonNode copy = json(get(member(), path(T2Fixture.BOARD)));
        String version = copy.at("/board/title").asString();
        assertThat(copy.at("/cards/0/title").asString()).isEqualTo(version);
        assertThat(copy.at("/cards/0/comments").findValuesAsString("content")).contains(version);
        assertThat(copy.at("/cards/0/checklist/0/content").asString()).isEqualTo(version);
        assertThat(copy.at("/cards/0/attachments").findValuesAsString("name")).contains(version);
        last = Integer.parseInt(version.substring(1));
        first = first < 0 ? last : first;
      }
      stop.set(true);
      writer.get();
      assertThat(last).as("des écritures ont eu lieu pendant les lectures").isGreaterThan(first);
    } finally {
      stop.set(true);
      pool.shutdownNow();
    }
  }

  private static void write(int version) {
    String v = "'v" + version + "'";
    BoardDatabase.rootExecute(
        List.of(
            "START TRANSACTION",
            "UPDATE taskora.board SET title = " + v + " WHERE id = 2101",
            "UPDATE taskora.card SET title = " + v + " WHERE id = 3001",
            "UPDATE taskora.comment SET content = " + v + " WHERE id = 6001",
            "UPDATE taskora.checklist_item SET content = " + v + " WHERE id = 6101",
            "UPDATE taskora.attachment SET name = " + v + " WHERE id = 5003",
            "COMMIT"));
  }
}
