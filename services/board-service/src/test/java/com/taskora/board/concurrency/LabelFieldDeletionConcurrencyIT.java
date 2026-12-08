package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.T2Requests;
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
 * SC-CARD-045 — suppression d'une étiquette E et d'un champ F pendant que d'autres requêtes posent
 * E sur des cartes ({@code PATCH /cards/{id} {"labelIds":[E]}}, route T2) et des valeurs de F
 * ({@code PUT /cards/{id}/custom-fields/F}), {@value #RUNS} exécutions : aucune 5xx, aucune carte
 * ne garde E, aucune valeur de F ne subsiste, {@code board.tx.retry.exhausted} inchangée. Statuts
 * permis : suppression 204 ; {@code PATCH} 200 (étiquette disparue ignorée en silence, comme une
 * étiquette d'un autre tableau) ; {@code PUT} 200 ou 404 {@code Ressource introuvable.} (champ
 * disparu).
 */
@Tag("concurrency")
@TestPropertySource(properties = "board.test.isolated-context=t3-concurrency")
class LabelFieldDeletionConcurrencyIT extends T3ApiTestBase {
  private static final int RUNS = 100;
  private static final List<Integer> CARDS = T3Fixture.CARDS_E_F;

  private record Call(String kind, int status, String body) {}

  private Callable<Call> call(String kind, String method, String path, String body) {
    String token = owner();
    return () -> {
      RawResponse r = raw(method, token, path, body);
      return new Call(kind, r.status(), r.body());
    };
  }

  /** Nouvelle étiquette et nouveau champ (avec une valeur sur chaque carte) pour l'exécution. */
  private static void seed(int label, int field) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.label (id, name, color, board_id) VALUES (?, 'E course', '#ef4444', ?)",
        label,
        T3Fixture.BOARD);
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.custom_field (id, name, type, options, show_on_card, position,"
            + " board_id) VALUES (?, 'F course', 'text', '[]', 1, 20, ?)",
        field,
        T3Fixture.BOARD);
    for (int i = 0; i < CARDS.size(); i += 2) {
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.card_label (card_id, label_id) VALUES (?, ?)", CARDS.get(i), label);
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.custom_field_value (value, card_id, field_id) VALUES ('\"v\"', ?, ?)",
          CARDS.get(i),
          field);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-045 — DELETE de E et de F contre PATCH labelIds:[E] et PUT sur F, 100 exécutions :"
          + " 0 × 5xx, aucune carte avec E, aucune valeur de F, board_tx_retry_exhausted_total = 0")
  void deletionRacesWithWrites() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    List<String> failures = new ArrayList<>();
    for (int run = 0; run < RUNS; run++) {
      int label = 50_000 + run;
      int field = 51_000 + run;
      seed(label, field);
      List<Callable<Call>> tasks = new ArrayList<>();
      tasks.add(call("deleteLabel", "DELETE", Paths.label(label), null));
      tasks.add(call("deleteField", "DELETE", Paths.customField(field), null));
      for (int i = 0; i < CARDS.size(); i++) {
        int card = CARDS.get(i);
        tasks.add(
            call(
                "patchLabels",
                "PATCH",
                "/api/cards/" + card,
                T2Requests.body("labelIds", List.of(label))));
        tasks.add(
            call(
                "putValue",
                "PUT",
                Paths.customValue(card, field),
                "{\"value\":\"course " + run + "\"}"));
      }
      for (Call c : ConcurrentRequests.together(tasks)) {
        boolean ok =
            switch (c.kind()) {
              case "deleteLabel", "deleteField" -> c.status() == 204;
              case "patchLabels" -> c.status() == 200;
              default ->
                  c.status() == 200
                      || (c.status() == 404 && c.body().contains("Ressource introuvable."));
            };
        if (!ok) {
          failures.add("exécution " + run + " " + c);
        }
      }
      assertThat(count("SELECT COUNT(*) FROM taskora.card_label WHERE label_id = ?", label))
          .as("exécution %d : aucune carte ne garde E", run)
          .isZero();
      assertThat(count("SELECT COUNT(*) FROM taskora.custom_field_value WHERE field_id = ?", field))
          .as("exécution %d : aucune valeur de F", run)
          .isZero();
      assertThat(count("SELECT COUNT(*) FROM taskora.label WHERE id = ?", label)).isZero();
      assertThat(count("SELECT COUNT(*) FROM taskora.custom_field WHERE id = ?", field)).isZero();
    }
    assertThat(failures).as("statuts inattendus (5xx compris)").isEmpty();
    assertThat(LotAPositions.retryExhausted(context) - exhaustedBefore)
        .as("board_tx_retry_exhausted_total")
        .isZero();
  }
}
