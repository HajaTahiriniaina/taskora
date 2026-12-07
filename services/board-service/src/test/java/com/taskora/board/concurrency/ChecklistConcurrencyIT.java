package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotBCards;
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
 * SC-CARD-049, SC-CARD-046 — 10 ajouts de checklist en parallèle sur une carte (verrou {@code card}
 * FOR UPDATE, position {@code max + 1}), {@value #RUNS} exécutions : 10 × 201, positions distinctes
 * (0 à 9 sur une carte vierge ; 3 à 12 après une suppression sur une carte de 3 éléments), 10
 * entrées {@code checklist_added}, aucune 5xx, {@code board.tx.retry.exhausted} inchangée.
 */
@Tag("concurrency")
@TestPropertySource(properties = "board.test.isolated-context=t3-concurrency")
class ChecklistConcurrencyIT extends T3ApiTestBase {
  private static final int RUNS = 100;
  private static final int PARALLEL = 10;

  private List<Integer> positions(int card) {
    List<Integer> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT position FROM taskora.checklist_item WHERE card_id = ? ORDER BY position",
            card)) {
      out.add(((Number) r.get("position")).intValue());
    }
    return out;
  }

  private List<String> run(int card, int run) throws Exception {
    List<Callable<RawResponse>> tasks = new ArrayList<>();
    List<String> tokens = List.of(owner(), admin(), member(), member2());
    for (int i = 0; i < PARALLEL; i++) {
      String token = tokens.get(i % tokens.size());
      String body = "{\"content\":\"Course " + run + "-" + i + "\"}";
      tasks.add(() -> raw("POST", token, Paths.checklist(card), body));
    }
    List<String> failures = new ArrayList<>();
    for (RawResponse r : ConcurrentRequests.together(tasks)) {
      if (r.status() != 201) {
        failures.add("exécution " + run + " : " + r.status() + " " + r.body());
      }
    }
    return failures;
  }

  @Test
  @DisplayName(
      "SC-CARD-049 — 10 ajouts de checklist en parallèle sur une carte vierge × 100 : positions 0"
          + " à 9 distinctes, 10 checklist_added, 0 × 5xx, board_tx_retry_exhausted_total = 0")
  void parallelAddsOnBlankCard() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    int card = T3Fixture.CARD_BLANK;
    List<String> failures = new ArrayList<>();
    for (int r = 0; r < RUNS; r++) {
      BoardDatabase.rootExecute("DELETE FROM taskora.checklist_item WHERE card_id = ?", card);
      long before = LotBCards.lastActivityId();
      failures.addAll(run(card, r));
      assertThat(positions(card))
          .as("exécution %d : positions distinctes", r)
          .containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8, 9);
      assertThat(LotBCards.typesSince(before, card))
          .hasSize(PARALLEL)
          .containsOnly("checklist_added");
    }
    assertThat(failures).isEmpty();
    assertThat(LotAPositions.retryExhausted(context) - exhaustedBefore).isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-046 / SC-CARD-049 — carte de 3 éléments, 2ᵉ supprimé, puis 10 ajouts parallèles :"
          + " positions 0, 2 puis 3 à 12, sans doublon")
  void parallelAddsAfterDeletion() throws Exception {
    int card = T3Fixture.CARD_CHECKLIST;
    assertThat(raw("DELETE", owner(), Paths.checklistItem(T3Fixture.ITEM_TWO), null).status())
        .isEqualTo(204);
    assertThat(run(card, 0)).isEmpty();
    assertThat(positions(card)).containsExactly(0, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
  }
}
