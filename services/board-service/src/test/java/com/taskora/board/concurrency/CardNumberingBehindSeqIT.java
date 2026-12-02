package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-CARD-002 et SC-CARD-032, B-ADR-14 points 13 et 14 (revue T2, B6) — numérotation tolérante : un
 * {@code card_seq} <b>inférieur</b> au plus grand numéro du tableau (état que Symfony laisse sous
 * concurrence, sans verrou) ne doit ni produire de 500 (clé {@code (board_id, number)} en double)
 * ni faire réutiliser un numéro. Sans Symfony : l'état est posé en SQL, puis board-service seul
 * crée.
 */
@Tag("concurrency")
class CardNumberingBehindSeqIT extends LotATestBase {
  private static final int BOARD = T2Fixture.BOARD;
  private static final List<Integer> LISTS =
      List.of(T2Fixture.LIST_TODO, T2Fixture.LIST_FILTERS, T2Fixture.LIST_EMPTY);
  private static final int CREATIONS = 30;

  private record Created(int status, String body) {}

  private List<Callable<Created>> creations(int count) {
    List<Callable<Created>> tasks = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      int list = LISTS.get(i % LISTS.size());
      String body = T2Requests.body("title", "Après Symfony " + i);
      tasks.add(() -> {
        RawResponse r = raw("POST", owner(), T2Requests.Paths.listCards(list), body);
        return new Created(r.status(), r.body());
      });
    }
    return tasks;
  }

  @Test
  @DisplayName(
      "SC-CARD-002 / SC-CARD-032 (B6) — card_seq en retard sur le plus grand numéro : 30 créations parallèles par board-service, 0 × 5xx, numéros distincts tous supérieurs au plus grand existant, aucun réutilisé, card_seq final = plus grand numéro, V3 vert")
  void parallelCreationsWithSeqBehindHighestNumber() throws Exception {
    int highestBefore = Collections.max(T2Sql.cardNumbers(BOARD));
    int stale = highestBefore - 40;
    BoardDatabase.rootExecute("UPDATE taskora.board SET card_seq = ? WHERE id = ?", stale, BOARD);
    assertThat(T2Sql.cardSeq(BOARD)).as("état de départ posé en SQL").isLessThan(highestBefore);
    List<Integer> numbersBefore = T2Sql.cardNumbers(BOARD);

    List<Created> results = ConcurrentRequests.together(creations(CREATIONS));

    assertThat(results)
        .as("statuts : 0 × 5xx, tous 201 (%s)", results)
        .extracting(Created::status)
        .containsOnly(201)
        .hasSize(CREATIONS);
    List<Integer> numbers = new ArrayList<>();
    for (Created c : results) {
      JsonNode card = JSON.readTree(c.body());
      numbers.add(card.get("number").asInt());
    }
    numbers = numbers.stream().sorted().toList();
    assertThat(numbers).as("numéros distincts").doesNotHaveDuplicates();
    assertThat(numbers)
        .as("tous supérieurs au plus grand numéro existant (%d)", highestBefore)
        .allMatch(n -> n > highestBefore);
    assertThat(numbers).as("aucun numéro déjà utilisé").doesNotContainAnyElementsOf(numbersBefore);
    int highest = numbers.getLast();
    assertThat(T2Sql.cardNumbers(BOARD))
        .as("numéros du tableau : distincts")
        .doesNotHaveDuplicates();
    assertThat(T2Sql.cardSeq(BOARD)).as("card_seq rattrapé = plus grand numéro").isEqualTo(highest);
    assertThat(highest)
        .as("pas de numéro brûlé : 30 créations, 30 numéros consécutifs")
        .isEqualTo(highestBefore + CREATIONS);
    assertThat(numbers)
        .isEqualTo(
            IntStream.rangeClosed(highestBefore + 1, highestBefore + CREATIONS).boxed().toList());
    assertThat(verifyReport().counters())
        .containsEntry("V3.card_seq_behind", 0L)
        .containsEntry("V3.duplicate_numbers", 0L);
  }
}
