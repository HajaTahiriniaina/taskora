package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.T3ApiTestBase;
import com.taskora.board.support.T3Fixture;
import com.taskora.board.support.T3Requests.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * SC-CARD-049, SC-CARD-046 — 10 créations de champs en parallèle sur un tableau (verrou {@code
 * board} FOR UPDATE, position {@code max + 1}), {@value #RUNS} exécutions : 10 × 201, positions
 * distinctes à la suite de la plus grande ({@link T3Fixture#NEXT_FIELD_POSITION} à +9), aucune 5xx,
 * {@code board.tx.retry.exhausted} inchangée.
 */
@Tag("concurrency")
@TestPropertySource(properties = "board.test.isolated-context=t3-concurrency")
class CustomFieldConcurrencyIT extends T3ApiTestBase {
  private static final int RUNS = 100;
  private static final int PARALLEL = 10;

  private static List<Integer> newPositions() {
    List<Integer> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT position FROM taskora.custom_field WHERE board_id = ? AND name LIKE 'Course %'"
                + " ORDER BY position",
            T3Fixture.BOARD)) {
      out.add(((Number) r.get("position")).intValue());
    }
    return out;
  }

  @Test
  @DisplayName(
      "SC-CARD-049 — 10 créations de champs en parallèle × 100 : positions 7 à 16 distinctes, 0 ×"
          + " 5xx, board_tx_retry_exhausted_total = 0")
  void parallelCreations() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    List<String> failures = new ArrayList<>();
    List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < PARALLEL; i++) {
      expected.add(T3Fixture.NEXT_FIELD_POSITION + i);
    }
    List<String> tokens = List.of(owner(), admin(), member(), member2());
    for (int run = 0; run < RUNS; run++) {
      BoardDatabase.rootExecute(
          "DELETE FROM taskora.custom_field WHERE board_id = ? AND name LIKE 'Course %'",
          T3Fixture.BOARD);
      List<Callable<RawResponse>> tasks = new ArrayList<>();
      for (int i = 0; i < PARALLEL; i++) {
        String token = tokens.get(i % tokens.size());
        String body = "{\"name\":\"Course " + run + "-" + i + "\",\"type\":\"number\"}";
        tasks.add(() -> raw("POST", token, Paths.customFields(T3Fixture.BOARD), body));
      }
      for (RawResponse r : ConcurrentRequests.together(tasks)) {
        if (r.status() != 201) {
          failures.add("exécution " + run + " : " + r.status() + " " + r.body());
        }
      }
      assertThat(newPositions()).as("exécution %d", run).containsExactlyElementsOf(expected);
    }
    assertThat(failures).isEmpty();
    assertThat(LotAPositions.retryExhausted(context) - exhaustedBefore).isZero();
  }
}
