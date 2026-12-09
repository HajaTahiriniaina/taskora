package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.adapter.in.scheduling.TrashPurgeScheduler;
import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.in.TrashPurgePassReport.Outcome;
import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-TRASH-012 — autorisation locale {@code BOARD_PURGE_ENABLED} : avec {@code
 * board.purge.enabled=false} (état de {@link T5ApiTestBase}), la passe due est jouée mais sautée
 * ({@code reason=disabled}) même si l'interrupteur désigne board-service ; l'état effectif est
 * journalisé en nombres et mots-clés seulement. Les routes de suppression restent actives.
 */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class TrashPurgeSwitchIT extends T5ApiTestBase {
  private static final Path SWITCH_FILE = switchFile();

  private static Path switchFile() {
    try {
      Path dir = Files.createTempDirectory("t5-switch-it");
      dir.toFile().deleteOnExit();
      Path f = dir.resolve("upstreams.conf");
      Files.writeString(f, "map \"\" $trash_purge_owner { default \"board\"; }\n");
      f.toFile().deleteOnExit();
      return f;
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void purgeProperties(DynamicPropertyRegistry r) {
    r.add("board.purge.switch-file", SWITCH_FILE::toString);
    r.add("board.purge.first-delay", () -> "PT5M");
    r.add("board.purge.interval", () -> "PT6H");
    r.add("board.purge.tick", () -> "PT24H");
  }

  private TrashPurgeScheduler scheduler() {
    return bean(TrashPurgeScheduler.class);
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — BOARD_PURGE_ENABLED=false : la passe due est sautée (disabled) même avec l'interrupteur sur board ; rien n'est purgé")
  void disabledSkipsEvenWhenSwitchSaysBoard(CapturedOutput output) {
    T5Fixture.trashedBeforeBound("card", T5Fixture.CARD_TRASHED, 1);
    CLOCK.advance(Duration.ofDays(1));
    TrashPurgePassReport r = scheduler().tick().orElseThrow();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("disabled");
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isTrue();
    assertThat(outbox()).isEmpty();
    assertThat(output.getOut())
        .contains("trash-purge pass side=board outcome=skipped reason=disabled owner=board");
  }

  @Test
  @DisplayName("SC-TRASH-012 — l'état effectif est journalisé : enabled=off owner=board active=no")
  void effectiveStateLogged(CapturedOutput output) {
    scheduler().tick();
    assertThat(output.getOut())
        .contains("trash-purge switch side=board enabled=off owner=board active=no");
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — la purge désactivée ne désactive pas les routes : DELETE /api/trash/cards/{id} répond 204")
  void routesStillWork() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(cardExists(T5Fixture.CARD_TRASHED)).isFalse();
  }
}
