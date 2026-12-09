package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-008 (strict avant le seuil) et SC-TRASH-005 — un élément est purgeable en mode {@code
 * USER} s'il est dans la corbeille ; en mode {@code SCHEDULE} si {@code deleted_at} est strictement
 * antérieur au seuil (comme {@code deletedAt < :d} de Symfony), à la seconde près.
 */
class PurgeModeTest {
  private static final LocalDateTime BOUND = LocalDateTime.parse("2026-10-28T11:00:00");

  @Test
  @DisplayName(
      "SC-TRASH-008 — SCHEDULE : strictement avant le seuil seulement (-1 s oui, = non, +1 s non)")
  void scheduleIsStrict() {
    assertThat(PurgeMode.SCHEDULE.purgeable(BOUND.minusSeconds(1), BOUND)).isTrue();
    assertThat(PurgeMode.SCHEDULE.purgeable(BOUND, BOUND)).isFalse();
    assertThat(PurgeMode.SCHEDULE.purgeable(BOUND.plusSeconds(1), BOUND)).isFalse();
    assertThat(PurgeMode.SCHEDULE.purgeable(BOUND.minusDays(1), BOUND)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — SCHEDULE : un élément vivant (deleted_at NULL) n'est jamais purgeable")
  void scheduleNeverPurgesLive() {
    assertThat(PurgeMode.SCHEDULE.purgeable(null, BOUND)).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — USER : purgeable dès qu'il est dans la corbeille, quelle que soit sa date ; jamais vivant")
  void userOnlyNeedsTrash() {
    assertThat(PurgeMode.USER.purgeable(BOUND.plusDays(29), BOUND)).isTrue();
    assertThat(PurgeMode.USER.purgeable(BOUND.minusYears(1), BOUND)).isTrue();
    assertThat(PurgeMode.USER.purgeable(null, BOUND)).isFalse();
  }
}
