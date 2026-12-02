package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-002 et SC-CARD-032 (board-service seul) — numérotation sous concurrence : {@code UPDATE
 * board SET card_seq = LAST_INSERT_ID(card_seq + 1)} dans la transaction de création (B-ADR-4 §1,
 * B-ADR-14 point 1). Le volet « board-service et Symfony sur la même base » est au lot compat.
 */
@Tag("concurrency")
class CardNumberingConcurrencyIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final List<Integer> LISTS =
      List.of(T2Fixture.LIST_TODO, T2Fixture.LIST_FILTERS, T2Fixture.LIST_EMPTY);

  private record Created(int status, String body) {}

  private List<Callable<Created>> creations(int count, List<Integer> lists) {
    List<Callable<Created>> tasks = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      int list = lists.get(i % lists.size());
      String body = T2Requests.body("title", "Parallèle " + i);
      tasks.add(() -> {
        RawResponse r = raw("POST", owner(), T2Requests.Paths.listCards(list), body);
        return new Created(r.status(), r.body());
      });
    }
    return tasks;
  }

  private static List<Integer> numbersOf(List<Created> results) {
    List<Integer> numbers = new ArrayList<>();
    for (Created c : results) {
      numbers.add(JSON.readTree(c.body()).get("number").asInt());
    }
    return numbers.stream().sorted().toList();
  }

  @Test
  @DisplayName(
      "SC-CARD-002 — 50 créations parallèles dans 3 listes : 50 × 201, numéros distincts et consécutifs 176 à 225, aucun 500, card_seq = 225, V3 vert")
  void fiftyParallelCreationsGetConsecutiveNumbers() throws Exception {
    List<Created> results = ConcurrentRequests.together(creations(50, LISTS));

    assertThat(results).extracting(Created::status).containsOnly(201).hasSize(50);
    List<Integer> numbers = numbersOf(results);
    assertThat(numbers).doesNotHaveDuplicates();
    assertThat(numbers.getFirst()).isEqualTo(T2Fixture.BOARD_SEQ + 1);
    assertThat(numbers.getLast()).isEqualTo(T2Fixture.BOARD_SEQ + 50);
    assertThat(numbers)
        .as("consécutifs")
        .isEqualTo(java.util.stream.IntStream.rangeClosed(176, 225).boxed().toList());
    assertThat(T2Sql.cardSeq(BOARD)).isEqualTo(225);
    assertThat(verifyReport().counters())
        .containsEntry("V3.card_seq_behind", 0L)
        .containsEntry("V3.duplicate_numbers", 0L);
    assertThat(LotAPositions.retryExhausted(context)).isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-002 — 50 créations parallèles : positions contiguës dans chaque liste (V1), chaque carte à sa place")
  void parallelCreationsKeepPositionsContiguous() throws Exception {
    List<Created> results = ConcurrentRequests.together(creations(50, LISTS));

    assertThat(results).extracting(Created::status).containsOnly(201);
    assertInvariantsExceptBigList();
    assertThat(T2Sql.openPositionsContiguous(T2Fixture.LIST_TODO)).isTrue();
    assertThat(T2Sql.openPositionsContiguous(T2Fixture.LIST_EMPTY)).isTrue();
    assertThat(T2Sql.openPositions(T2Fixture.LIST_EMPTY))
        .as("16 des 50 créations vont dans la liste vide")
        .hasSize(16);
    assertThat(T2Sql.openPositions(T2Fixture.LIST_TODO)).hasSize(5 + 17);
    List<Integer> positionsInEmptyList = new ArrayList<>();
    for (Created c : results) {
      JsonNode card = JSON.readTree(c.body());
      if (card.get("listId").asInt() == T2Fixture.LIST_EMPTY) {
        positionsInEmptyList.add(card.get("position").asInt());
      }
    }
    assertThat(positionsInEmptyList.stream().sorted().toList())
        .as("chaque réponse porte une position distincte, 0 à 15")
        .isEqualTo(java.util.stream.IntStream.range(0, 16).boxed().toList());
  }

  @Test
  @DisplayName(
      "SC-CARD-032 — tableau importé (card_seq 249) : 20 créations parallèles reçoivent 250 à 269, V3 vert, aucun 500")
  void importedBoardKeepsCountingAfterTheImport() throws Exception {
    List<Created> results =
        ConcurrentRequests.together(creations(20, List.of(T2Fixture.LIST_IMPORT)));

    assertThat(results).extracting(Created::status).containsOnly(201);
    assertThat(numbersOf(results))
        .isEqualTo(java.util.stream.IntStream.rangeClosed(250, 269).boxed().toList());
    assertThat(T2Sql.cardSeq(T2Fixture.BOARD_IMPORTED)).isEqualTo(269);
    assertThat(verifyReport().counters())
        .containsEntry("V3.card_seq_behind", 0L)
        .containsEntry("V3.duplicate_numbers", 0L);
  }

  @Test
  @DisplayName(
      "SC-CARD-002 — des échecs de validation en parallèle ne consomment aucun numéro : seuls les 20 titres valides en reçoivent")
  void refusedRequestsConsumeNoNumber() throws Exception {
    List<Callable<Created>> tasks = new ArrayList<>(creations(20, LISTS));
    for (int i = 0; i < 20; i++) {
      tasks.add(() -> {
        RawResponse r =
            raw(
                "POST",
                owner(),
                T2Requests.Paths.listCards(T2Fixture.LIST_TODO),
                "{\"title\":\"\"}");
        return new Created(r.status(), r.body());
      });
    }

    List<Created> results = ConcurrentRequests.together(tasks);

    assertThat(results.stream().filter(c -> c.status() == 201)).hasSize(20);
    assertThat(results.stream().filter(c -> c.status() == 400)).hasSize(20);
    assertThat(T2Sql.cardSeq(BOARD)).isEqualTo(T2Fixture.BOARD_SEQ + 20);
  }
}
