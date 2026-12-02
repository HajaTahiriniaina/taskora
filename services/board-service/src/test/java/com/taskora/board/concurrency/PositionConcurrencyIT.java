package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Requests.Paths;
import com.taskora.board.support.T2Sql;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-033 (et SC-CARD-008) — 100 opérations concurrentes mêlant création, déplacement dans la
 * liste et entre les listes, archivage, restauration d'archive, mise à la corbeille et restauration
 * de la corbeille sur deux listes de 20 cartes ouvertes (graine {@link
 * LotAPositions#seedTwoLists()}), 20 répétitions : après chacune, V1 et V2 verts, aucune carte
 * perdue, aucune 5xx (un interblocage est rejoué en interne), aucune reprise épuisée.
 */
@Tag("concurrency")
class PositionConcurrencyIT extends LotATestBase {
  private static final int REPETITIONS = 20;

  private record Op(String kind, int status) {}

  private Callable<Op> call(String kind, String method, String token, String path, String body) {
    return () -> new Op(kind, raw(method, token, path, body).status());
  }

  /**
   * 100 opérations : 15 créations, 20 déplacements internes, 20 croisés, 15 archivages, 10
   * corbeille, 10 + 10 restaurations.
   */
  private List<Callable<Op>> operations(Random random) {
    List<String> tokens = List.of(owner(), admin(), member(), member2());
    List<Integer> open = new ArrayList<>(LotAPositions.seededOpenCards());
    Collections.shuffle(open, random);
    List<Integer> archivedPool = new ArrayList<>(LotAPositions.seededArchivedCards());
    List<Integer> trashedPool = new ArrayList<>(LotAPositions.seededTrashedCards());
    Collections.shuffle(archivedPool, random);
    Collections.shuffle(trashedPool, random);
    List<Callable<Op>> ops = new ArrayList<>();
    int next = 0;
    for (int i = 0; i < 15; i++) {
      int list = random.nextBoolean() ? LotAPositions.LIST_A : LotAPositions.LIST_B;
      ops.add(
          call(
              "create",
              "POST",
              tokens.get(i % 4),
              Paths.listCards(list),
              T2Requests.body("title", "Créée " + i)));
    }
    for (int i = 0; i < 15; i++) {
      ops.add(
          call("archive", "POST", tokens.get(i % 4), Paths.archiveCard(open.get(next++)), null));
    }
    for (int i = 0; i < 10; i++) {
      ops.add(call("trash", "DELETE", tokens.get(i % 4), Paths.card(open.get(next++)), null));
    }
    for (int i = 0; i < 20; i++) {
      int card = open.get(random.nextInt(open.size()));
      int list = card <= 8020 ? LotAPositions.LIST_A : LotAPositions.LIST_B;
      ops.add(
          call(
              "moveSame",
              "POST",
              tokens.get(i % 4),
              Paths.moveCard(card),
              T2Requests.body("listId", list, "position", random.nextInt(24) - 2)));
    }
    for (int i = 0; i < 20; i++) {
      int card = open.get(random.nextInt(open.size()));
      int list = card <= 8020 ? LotAPositions.LIST_B : LotAPositions.LIST_A;
      ops.add(
          call(
              "moveCross",
              "POST",
              tokens.get(i % 4),
              Paths.moveCard(card),
              T2Requests.body("listId", list, "position", random.nextInt(24) - 2)));
    }
    for (int i = 0; i < 10; i++) {
      ops.add(
          call(
              "restoreArchived",
              "POST",
              tokens.get(i % 4),
              Paths.restoreArchivedCard(archivedPool.get(i)),
              null));
    }
    for (int i = 0; i < 10; i++) {
      ops.add(
          call(
              "restoreTrashed",
              "POST",
              tokens.get(i % 4),
              Paths.restoreTrashedCard(trashedPool.get(i)),
              null));
    }
    Collections.shuffle(ops, random);
    return ops;
  }

  @Test
  @DisplayName(
      "SC-CARD-033 — 100 opérations mixtes concurrentes × 20 répétitions : V1 et V2 verts à chaque répétition, aucune carte perdue, 0 × 5xx")
  void mixedOperationsKeepPositionsContiguous() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    for (int rep = 0; rep < REPETITIONS; rep++) {
      BoardDatabase.loadReference();
      BoardDatabase.loadT2();
      LotAPositions.seedTwoLists();
      long cardsBefore = count("SELECT COUNT(*) FROM taskora.card WHERE board_id = 2101");

      List<Op> results = ConcurrentRequests.together(operations(new Random(1000L + rep)));

      String what = "répétition " + rep;
      assertThat(results).hasSize(100);
      assertThat(results)
          .as("%s : aucune 5xx", what)
          .allSatisfy(op -> assertThat(op.status()).isLessThan(500));
      int created = 0;
      for (Op op : results) {
        switch (op.kind()) {
          case "create" -> {
            assertThat(op.status()).as("%s : création", what).isEqualTo(201);
            created++;
          }
          case "archive", "restoreArchived", "restoreTrashed" ->
              assertThat(op.status()).as("%s : %s", what, op.kind()).isEqualTo(200);
          case "trash" -> assertThat(op.status()).as("%s : corbeille", what).isEqualTo(204);
          default ->
              assertThat(op.status())
                  .as(
                      "%s : %s (200, ou refus propre si la carte a été archivée ou supprimée entre-temps)",
                      what, op.kind())
                  .isIn(200, 400, 404);
        }
      }
      assertThat(created).isEqualTo(15);
      assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE board_id = 2101"))
          .as("%s : aucune carte perdue ni dupliquée", what)
          .isEqualTo(cardsBefore + 15);
      assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE list_id IN (2251, 2252)"))
          .as("%s : les cartes restent dans les deux listes", what)
          .isEqualTo(64 + 15);
      assertThat(T2Sql.openPositionsContiguous(LotAPositions.LIST_A))
          .as("%s : liste A %s", what, T2Sql.openPositions(LotAPositions.LIST_A))
          .isTrue();
      assertThat(T2Sql.openPositionsContiguous(LotAPositions.LIST_B))
          .as("%s : liste B %s", what, T2Sql.openPositions(LotAPositions.LIST_B))
          .isTrue();
      assertInvariantsExceptBigList();
      assertThat(verifyReport().counters())
          .as("%s : V1 (hors grande liste) et V2", what)
          .containsEntry("V2.closed_card_positions", 0L);
    }
    assertThat(LotAPositions.retryExhausted(context))
        .as("board_tx_retry_exhausted_total")
        .isEqualTo(exhaustedBefore);
  }

  @Test
  @DisplayName(
      "SC-CARD-008 — deux membres déplacent simultanément deux cartes de la même liste : positions contiguës et sans doublon, 200 et 200 (100 exécutions)")
  void twoMembersMoveTwoCardsOfTheSameList() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    for (int run = 0; run < 100; run++) {
      BoardDatabase.rootExecute(
          "UPDATE taskora.card SET position = id - 3001 WHERE list_id = 2201 AND id BETWEEN 3001 AND 3005");
      int first = 3001 + run % 5;
      int second = 3001 + (run + 2) % 5;
      int firstTo = (run * 3) % 5;
      int secondTo = (run * 7 + 1) % 5;

      List<Integer> statuses =
          ConcurrentRequests.together(
              List.of(
                  () ->
                      raw(
                              "POST",
                              owner(),
                              Paths.moveCard(first),
                              T2Requests.body("listId", 2201, "position", firstTo))
                          .status(),
                  () ->
                      raw(
                              "POST",
                              member(),
                              Paths.moveCard(second),
                              T2Requests.body("listId", 2201, "position", secondTo))
                          .status()));

      assertThat(statuses).as("exécution %d", run).containsExactly(200, 200);
      assertThat(T2Sql.openPositions(2201))
          .as("exécution %d : %s", run, T2Sql.openCardIds(2201))
          .containsExactly(0, 1, 2, 3, 4);
    }
    assertThat(LotAPositions.retryExhausted(context)).isEqualTo(exhaustedBefore);
  }
}
