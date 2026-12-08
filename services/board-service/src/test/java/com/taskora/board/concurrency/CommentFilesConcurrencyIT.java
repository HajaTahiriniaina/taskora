package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.StorageInspectionStub;
import com.taskora.board.support.StorageInspectionStub.Obj;
import com.taskora.board.support.T4ApiTestBase;
import com.taskora.board.support.T4Fixture;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * SC-COMMENT-019 — deux commentaires simultanés citant le même fichier nouveau, {@value #RUNS}
 * exécutions (Symfony : violation de l'index unique {@code storage_key}, 500 pour l'un) : 0 × 5xx,
 * les deux en 201, une seule pièce jointe pour la clé, une seule activité {@code attachment},
 * {@code board.tx.retry.exhausted} inchangée. Exécutions paires : même carte (verrou {@code card},
 * la clé devient connue à la relecture dans la transaction) ; impaires : deux cartes (course sur
 * l'index unique, 1062 → transaction rejouée, B-ADR-16 point 4).
 */
@Tag("concurrency")
@TestPropertySource(properties = "board.test.isolated-context=t4-concurrency")
class CommentFilesConcurrencyIT extends T4ApiTestBase {
  private static final int RUNS = 100;

  private static String key(int run) {
    return T4Fixture.fileKey(5000 + run, "course.pdf");
  }

  private Callable<RawResponse> comment(String token, int card, int run) {
    return () ->
        raw(
            "POST",
            token,
            "/api/cards/" + card + "/comments",
            content(
                "<p>t4-secret-course " + run + " <a href=\"/uploads/" + key(run) + "\">c</a></p>"));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-019 — 2 commentaires simultanés avec la même clé nouvelle × 100 : 0 × 5xx, deux 201, une pièce jointe, une activité, board_tx_retry_exhausted_total = 0")
  void sameNewKeyTwice() throws Exception {
    Map<String, Obj> storage = StorageInspectionStub.table();
    for (int run = 0; run < RUNS; run++) {
      storage.put(key(run), new Obj("application/pdf", 100 + run));
    }
    StorageInspectionStub.objects(storage);
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    List<String> failures = new ArrayList<>();

    for (int run = 0; run < RUNS; run++) {
      int other = run % 2 == 0 ? T4Fixture.CARD : T4Fixture.CARD_BLANK;
      long activitiesBefore = lastActivityId();
      List<RawResponse> rs =
          ConcurrentRequests.together(
              List.of(comment(owner(), T4Fixture.CARD, run), comment(member(), other, run)));
      int created = 0;
      for (RawResponse r : rs) {
        if (r.status() != 201) {
          failures.add("exécution " + run + " : " + r.status() + " " + r.body());
          continue;
        }
        JsonNode body = json(r.body());
        created += body.get("attachments").size();
      }
      assertThat(
              BoardDatabase.count(
                  "SELECT COUNT(*) FROM taskora.attachment WHERE storage_key = ?", key(run)))
          .as("exécution %d : une seule pièce jointe pour la clé", run)
          .isEqualTo(1);
      assertThat(created).as("exécution %d : une seule réponse la porte", run).isEqualTo(1);
      assertThat(
              BoardDatabase.count(
                  "SELECT COUNT(*) FROM taskora.activity WHERE id > ? AND type = 'attachment'",
                  activitiesBefore))
          .as("exécution %d : une activité attachment", run)
          .isEqualTo(1);
      assertThat(
              BoardDatabase.count(
                  "SELECT COUNT(*) FROM taskora.comment WHERE content LIKE ?",
                  "%t4-secret-course " + run + " %"))
          .as("exécution %d : deux commentaires", run)
          .isEqualTo(2);
    }
    assertThat(failures).as("statuts autres que 201 (5xx compris)").isEmpty();
    assertThat(LotAPositions.retryExhausted(context) - exhaustedBefore)
        .as("board_tx_retry_exhausted_total")
        .isZero();
  }
}
