package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import com.taskora.board.support.Together;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-013 — restauration et suppression définitive simultanées d'une même carte (50
 * répétitions) : une seule des deux gagne (restauration 200 puis suppression 404, ou suppression
 * 204 puis restauration 404), jamais d'état intermédiaire : si la restauration gagne, la carte est
 * vivante, intacte, sans événement ni message de clés ; si la suppression gagne, la carte et ses
 * pièces jointes ont disparu et exactement un événement et un message de clés existent.
 */
@Tag("concurrency")
class PurgeRestoreConcurrencyIT extends T5ApiTestBase {
  private static final int REPETITIONS = 50;

  private static void reseed() {
    BoardDatabase.loadReference();
    T5Fixture.load();
  }

  @Test
  @DisplayName(
      "SC-TRASH-013 — restauration et purge simultanées de la même carte : un seul vainqueur, aucun état intermédiaire (50 répétitions)")
  void restoreVersusPurge() throws Exception {
    int restored = 0;
    int purged = 0;
    for (int run = 0; run < REPETITIONS; run++) {
      reseed();
      List<Integer> codes =
          Together.run(
              List.of(
                  () ->
                      raw(
                              "POST",
                              alice(),
                              "/api/trash/cards/" + T5Fixture.CARD_TRASHED + "/restore",
                              null)
                          .status(),
                  () ->
                      raw("DELETE", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED, null)
                          .status()));
      String what = "exécution " + run + " : " + codes;
      boolean restoreWon = codes.getFirst() == 200;
      if (restoreWon) {
        restored++;
        assertThat(codes).as(what).containsExactly(200, 404);
        assertThat(cardExists(T5Fixture.CARD_TRASHED)).as(what).isTrue();
        assertThat(scalar("SELECT deleted_at FROM taskora.card WHERE id = 52301"))
            .as(what)
            .isNull();
        assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52301"))
            .as(what)
            .isEqualTo(3);
        assertThat(heldEvents("CardPurged")).as(what).isEmpty();
        assertThat(storageMessages()).as(what).isEmpty();
      } else {
        purged++;
        assertThat(codes).as(what).containsExactly(404, 204);
        assertThat(cardExists(T5Fixture.CARD_TRASHED)).as(what).isFalse();
        assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52301"))
            .as(what)
            .isZero();
        assertThat(heldEvents("CardPurged")).as(what).hasSize(1);
        assertThat(storageMessages()).as(what).hasSize(1);
      }
    }
    assertThat(restored + purged).isEqualTo(REPETITIONS);
  }

  @Test
  @DisplayName(
      "SC-TRASH-013 — séquence : la purge d'abord, puis la restauration → 404 ; la carte et ses pièces jointes ont disparu")
  void purgeThenRestore() {
    reseed();
    assertThat(raw("DELETE", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED, null).status())
        .isEqualTo(204);
    assertThat(
            raw("POST", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED + "/restore", null)
                .status())
        .isEqualTo(404);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
    assertThat(heldEvents("CardPurged")).hasSize(1);
  }

  @Test
  @DisplayName(
      "SC-TRASH-013 — séquence : la restauration d'abord, puis la purge → 404 ; la carte et ses pièces jointes sont intactes")
  void restoreThenPurge() {
    reseed();
    assertThat(
            raw("POST", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED + "/restore", null)
                .status())
        .isEqualTo(200);
    assertThat(raw("DELETE", alice(), "/api/trash/cards/" + T5Fixture.CARD_TRASHED, null).status())
        .isEqualTo(404);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52301")).isEqualTo(3);
    assertThat(heldEvents("CardPurged")).isEmpty();
    assertThat(storageMessages()).isEmpty();
  }
}
