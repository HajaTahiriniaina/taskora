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
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * SC-CARD-049 — deux {@code PUT} simultanés sur un couple (carte, champ) sans valeur, {@value
 * #RUNS} exécutions (Symfony : violation de la contrainte unique, 500 pour l'un) : 0 × 5xx, les
 * deux en 200, une seule ligne {@code custom_field_value}, une entrée d'historique par écriture
 * effective (valeurs différentes : 2 ; même valeur : 1, la seconde est identique, E26), {@code
 * board.tx.retry.exhausted} inchangée.
 */
@Tag("concurrency")
@TestPropertySource(properties = "board.test.isolated-context=t3-concurrency")
class CustomValueConcurrencyIT extends T3ApiTestBase {
  private static final int RUNS = 100;
  private static final int CARD = T3Fixture.CARD_BLANK;
  private static final int FIELD = T3Fixture.FIELD_TEXT;

  private Callable<RawResponse> put(String token, String value) {
    return () -> raw("PUT", token, Paths.customValue(CARD, FIELD), "{\"value\":\"" + value + "\"}");
  }

  @Test
  @DisplayName(
      "SC-CARD-049 — 2 PUT simultanés sur un couple sans valeur × 100 : 0 × 5xx, une seule ligne,"
          + " une entrée d'historique par écriture effective, board_tx_retry_exhausted_total = 0")
  void twoPutsOnAnEmptyPair() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    List<String> failures = new ArrayList<>();
    for (int run = 0; run < RUNS; run++) {
      BoardDatabase.rootExecute(
          "DELETE FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?", CARD, FIELD);
      boolean same = run % 2 == 0;
      String a = "a" + run;
      String b = same ? a : "b" + run;
      long before = LotBCards.lastActivityId();
      List<RawResponse> rs =
          ConcurrentRequests.together(List.of(put(owner(), a), put(member(), b)));
      for (RawResponse r : rs) {
        if (r.status() != 200) {
          failures.add("exécution " + run + " : " + r.status() + " " + r.body());
        }
      }
      assertThat(valueRows(CARD, FIELD)).as("exécution %d : une seule ligne", run).isEqualTo(1);
      String stored = storedValue(CARD, FIELD);
      assertThat(stored).as("exécution %d", run).isIn("\"" + a + "\"", "\"" + b + "\"");
      assertThat(LotBCards.typesSince(before, CARD))
          .as(
              "exécution %d (%s) : une entrée par écriture effective",
              run, same ? "même valeur" : "valeurs différentes")
          .hasSize(same ? 1 : 2)
          .containsOnly("field_set");
    }
    assertThat(failures).as("statuts autres que 200 (5xx compris)").isEmpty();
    assertThat(LotAPositions.retryExhausted(context) - exhaustedBefore)
        .as("board_tx_retry_exhausted_total")
        .isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-049 — PUT et effacement simultanés sur un couple sans valeur × 100 : 0 × 5xx, au plus"
          + " une ligne, historique cohérent avec l'état final")
  void putAndClear() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    List<String> failures = new ArrayList<>();
    for (int run = 0; run < RUNS; run++) {
      BoardDatabase.rootExecute(
          "DELETE FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?", CARD, FIELD);
      long before = LotBCards.lastActivityId();
      String token = owner();
      List<RawResponse> rs =
          ConcurrentRequests.together(
              List.of(
                  put(token, "v" + run),
                  () -> raw("PUT", token, Paths.customValue(CARD, FIELD), "{\"value\":null}")));
      for (RawResponse r : rs) {
        if (r.status() != 200) {
          failures.add("exécution " + run + " : " + r.status() + " " + r.body());
        }
      }
      long rows = valueRows(CARD, FIELD);
      List<String> types = LotBCards.typesSince(before, CARD);
      assertThat(rows).isBetween(0L, 1L);
      if (rows == 1) {
        assertThat(types).as("exécution %d : valeur restée", run).containsExactly("field_set");
      } else {
        assertThat(types)
            .as("exécution %d : effacement avant (rien) ou après (set puis cleared)", run)
            .isIn(List.of(), List.of("field_set", "field_cleared"));
      }
    }
    assertThat(failures).isEmpty();
    assertThat(LotAPositions.retryExhausted(context) - exhaustedBefore).isZero();
  }
}
