package com.taskora.board.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5Fixture;
import com.taskora.board.support.T5SchedulerTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-TRASH-020 à 022 — purge planifiée : mêmes règles que la purge à la demande ; rapport et
 * journal ne comptent que les clés vraiment publiées.
 */
@ExtendWith(OutputCaptureExtension.class)
class ScheduledPurgeSharedFilesIT extends T5SchedulerTestBase {
  private static final String CITED = "2026/12/52b00000000000000000000000000001.png";

  private static void describe(int card, String key) {
    BoardDatabase.rootExecute(
        "UPDATE taskora.card SET description = ? WHERE id = ?",
        "<p><img src=\"/uploads/" + key + "\"></p>",
        card);
  }

  @Test
  @DisplayName(
      "SC-TRASH-020 — passe planifiée : fichiers encore cités gardés, rapport et journal comptent les seules clés publiées")
  void keepsSharedAndCountsReleased(CapturedOutput output) {
    T5SchedulerTestBase.expire("card", T5Fixture.CARD_TRASHED);
    T5SchedulerTestBase.expire("board_list", T5Fixture.LIST_TRASHED);
    describe(T5Fixture.CARD_LIVE, T5Fixture.KEY_PHOTO);
    describe(T5Fixture.CARD_IN_TRASHED_BOARD_2, T5Fixture.KEY_LIST_LIVE);

    TrashPurgePassReport report = tickAfter(FIRST_DELAY).orElseThrow();

    assertThat(storageKeys())
        .containsExactly(
            T5Fixture.KEY_LIST_ARCHIVED,
            T5Fixture.KEY_LIST_TRASHED,
            T5Fixture.KEY_THUMB,
            T5Fixture.KEY_PREVIEW,
            T5Fixture.KEY_PLAN,
            T5Fixture.KEY_PHOTO_BIS);
    assertThat(report.keys()).isEqualTo(6);
    assertThat(report.messages()).isEqualTo(2);
    assertThat(output.getOut()).contains("lists=1 cards=1 keys=6 messages=2 failed=0");
  }

  @Test
  @DisplayName(
      "SC-TRASH-022 — deux cartes échues partagent un fichier cité : la seconde de la passe le libère, une fois")
  void lastOfThePassReleases() {
    T5SchedulerTestBase.expire("card", T5Fixture.CARD_TRASHED_NO_FILES);
    T5SchedulerTestBase.expire("card", T5Fixture.CARD_EMPTY_KEYS);
    describe(T5Fixture.CARD_TRASHED_NO_FILES, CITED);
    describe(T5Fixture.CARD_EMPTY_KEYS, CITED);

    TrashPurgePassReport report = tickAfter(FIRST_DELAY).orElseThrow();

    assertThat(report.cards()).isEqualTo(2);
    assertThat(storageKeys()).containsExactly(CITED);
    assertThat(report.keys()).isOne();
    assertThat(report.messages()).isOne();
  }
}
