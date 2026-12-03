package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests.Paths;
import com.taskora.board.support.T2Sql;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-035 — restaurations concurrentes en bas de liste : liste « Terminé » (2203) de 4 cartes
 * ouvertes (8101 à 8104), une carte archivée X (8105) et une carte Y (8106) dans la corbeille.
 * Restaurées en même temps, X et Y prennent les positions 4 et 5 (dans un ordre quelconque) ;
 * activités {@code unarchived {list}} et {@code restored {list}}. 20 répétitions.
 */
@Tag("concurrency")
class ConcurrentRestoreIT extends LotATestBase {
  private static final int LIST = T2Fixture.LIST_EMPTY;
  private static final int X = 8105;
  private static final int Y = 8106;
  private static final int REPETITIONS = 20;
  private static final String LIST_DATA = "{\"list\":\"Termin\\u00e9\"}";

  @BeforeEach
  void seed() {
    BoardDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
                + " number, board_id) VALUES"
                + " (8101, 'R1', 0, 0, 'none', '2026-11-20 12:00:00', 2203, 701, 2101),"
                + " (8102, 'R2', 1, 0, 'none', '2026-11-20 12:00:00', 2203, 702, 2101),"
                + " (8103, 'R3', 2, 0, 'none', '2026-11-20 12:00:00', 2203, 703, 2101),"
                + " (8104, 'R4', 3, 0, 'none', '2026-11-20 12:00:00', 2203, 704, 2101)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
                + " number, board_id, archived_at) VALUES"
                + " (8105, 'X archivée', -1, 0, 'none', '2026-11-20 12:00:00', 2203, 705, 2101,"
                + " '2026-11-10 08:00:00')",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
                + " number, board_id, deleted_at, deleted_by_id) VALUES"
                + " (8106, 'Y corbeille', -1, 0, 'none', '2026-11-20 12:00:00', 2203, 706, 2101,"
                + " '2026-11-24 09:00:00', 1)",
            "UPDATE taskora.board SET card_seq = 800 WHERE id = 2101"));
  }

  private static void resetXAndY() {
    BoardDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.activity WHERE card_id IN (8105, 8106)",
            "UPDATE taskora.card SET archived_at = '2026-11-10 08:00:00', position = -1 WHERE id = 8105",
            "UPDATE taskora.card SET deleted_at = '2026-11-24 09:00:00', deleted_by_id = 1,"
                + " position = -1 WHERE id = 8106"));
  }

  @Test
  @DisplayName(
      "SC-CARD-035 — X (archives) et Y (corbeille) restaurées en même temps : 200 et 200, positions 4 et 5 dans un ordre quelconque, activités unarchived et restored (20 répétitions)")
  void simultaneousRestoresTakeTheTwoBottomPositions() throws Exception {
    double exhaustedBefore = LotAPositions.retryExhausted(context);
    for (int run = 0; run < REPETITIONS; run++) {
      resetXAndY();

      List<Integer> statuses =
          ConcurrentRequests.together(
              List.of(
                  () -> raw("POST", owner(), Paths.restoreArchivedCard(X), null).status(),
                  () -> raw("POST", admin(), Paths.restoreTrashedCard(Y), null).status()));

      String what = "exécution " + run;
      assertThat(statuses).as(what).containsExactly(200, 200);
      assertThat(List.of(T2Sql.cardPosition(X), T2Sql.cardPosition(Y)))
          .as("%s : positions de X et Y", what)
          .containsExactlyInAnyOrder(4, 5);
      assertThat(T2Sql.openPositions(LIST)).as(what).containsExactly(0, 1, 2, 3, 4, 5);
      assertThat(T2Sql.activityTypes(X))
          .as("%s : activités de X", what)
          .containsExactly("unarchived");
      assertThat(T2Sql.activityTypes(Y))
          .as("%s : activités de Y", what)
          .containsExactly("restored");
      Map<String, Object> restored = T2Sql.activities(Y).getFirst();
      assertThat(T2Sql.activityData(((Number) restored.get("id")).intValue()))
          .as(what)
          .isEqualTo(LIST_DATA);
      Map<String, Object> unarchived = T2Sql.activities(X).getFirst();
      assertThat(T2Sql.activityData(((Number) unarchived.get("id")).intValue()))
          .as(what)
          .isEqualTo(LIST_DATA);
      assertThat(scalar("SELECT archived_at FROM taskora.card WHERE id = ?", X)).as(what).isNull();
      assertThat(scalar("SELECT deleted_at FROM taskora.card WHERE id = ?", Y)).as(what).isNull();
    }
    assertInvariantsExceptBigList();
    assertThat(LotAPositions.retryExhausted(context)).isEqualTo(exhaustedBefore);
  }

  @Test
  @DisplayName(
      "SC-CARD-035 — restauration simultanée d'une carte archivée et d'une création en bas de la même liste : positions distinctes et contiguës")
  void restoreVersusCreationKeepsPositionsDistinct() throws Exception {
    for (int run = 0; run < REPETITIONS; run++) {
      resetXAndY();
      BoardDatabase.rootExecute("DELETE FROM taskora.card WHERE list_id = 2203 AND id > 8106");

      List<Integer> statuses =
          ConcurrentRequests.together(
              List.of(
                  () -> raw("POST", owner(), Paths.restoreArchivedCard(X), null).status(),
                  () ->
                      raw("POST", admin(), Paths.listCards(LIST), "{\"title\":\"Nouvelle\"}")
                          .status()));

      assertThat(statuses).as("exécution %d", run).containsExactly(200, 201);
      assertThat(T2Sql.openPositionsContiguous(LIST))
          .as("exécution %d : %s", run, T2Sql.openPositions(LIST))
          .isTrue();
    }
  }
}
