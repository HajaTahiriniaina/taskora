package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-008 (cadence) et SC-TRASH-012 — la cadence de la purge planifiée (B-ADR-17 point 5) est
 * une machine à états pure, pilotée par des instants injectés : première passe après {@code
 * first-delay}, puis toutes les {@code interval}, nouvelle attente de {@code first-delay} à chaque
 * passage de l'état inactif à l'état actif, passe toujours jouée à son heure.
 */
class PurgeCadenceTest {
  private static final Instant START = Instant.parse("2026-11-27T10:00:00Z");
  private static final Duration FIRST = Duration.ofMinutes(5);
  private static final Duration EVERY = Duration.ofHours(6);

  private static PurgeCadence cadence() {
    return new PurgeCadence(START, FIRST, EVERY);
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — aucune passe avant start + first-delay ; la première passe tombe à start + 5 min")
  void firstPassAfterFirstDelay() {
    PurgeCadence c = cadence();
    assertThat(c.nextPassAt()).isEqualTo(START.plus(FIRST));
    assertThat(c.tick(START, true)).isFalse();
    assertThat(c.tick(START.plus(FIRST).minusSeconds(1), true)).isFalse();
    assertThat(c.tick(START.plus(FIRST), true)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — après une passe, la suivante tombe interval plus tard, ni avant ni après")
  void intervalAfterPass() {
    PurgeCadence c = cadence();
    Instant first = START.plus(FIRST);
    assertThat(c.tick(first, true)).isTrue();
    assertThat(c.nextPassAt()).isEqualTo(first.plus(EVERY));
    assertThat(c.tick(first.plus(EVERY).minusSeconds(1), true)).isFalse();
    assertThat(c.tick(first.plus(EVERY), true)).isTrue();
    assertThat(c.nextPassAt()).isEqualTo(first.plus(EVERY).plus(EVERY));
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — une passe due est toujours jouée, même si l'état est inactif (elle journalisera « sautée »)")
  void duePassPlayedEvenIfInactive() {
    PurgeCadence c = cadence();
    assertThat(c.tick(START.plus(FIRST), false)).isTrue();
    assertThat(c.nextPassAt()).isEqualTo(START.plus(FIRST).plus(EVERY));
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — inactif → actif : la prochaine passe est repoussée à maintenant + first-delay")
  void transitionToActiveRestartsFirstDelay() {
    PurgeCadence c = cadence();
    Instant inactive = START.plusSeconds(60);
    Instant active = START.plusSeconds(120);
    assertThat(c.tick(inactive, false)).isFalse();
    assertThat(c.tick(active, true)).isFalse();
    assertThat(c.nextPassAt()).isEqualTo(active.plus(FIRST));
    assertThat(c.tick(START.plus(FIRST), true)).as("l'ancienne échéance est abandonnée").isFalse();
    assertThat(c.tick(active.plus(FIRST), true)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — le premier tic observé actif n'est pas un passage : l'échéance de démarrage est conservée")
  void firstActiveTickIsNotATransition() {
    PurgeCadence c = cadence();
    assertThat(c.tick(START.plusSeconds(60), true)).isFalse();
    assertThat(c.nextPassAt()).isEqualTo(START.plus(FIRST));
    assertThat(c.tick(START.plus(FIRST), true)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — actif → inactif ne change pas l'échéance ; chaque nouveau passage inactif → actif la repousse")
  void everyTransitionRestarts() {
    PurgeCadence c = cadence();
    Instant t1 = START.plusSeconds(10);
    assertThat(c.tick(t1, false)).isFalse();
    Instant t2 = START.plusSeconds(20);
    assertThat(c.tick(t2, true)).isFalse();
    assertThat(c.nextPassAt()).isEqualTo(t2.plus(FIRST));
    Instant t3 = START.plusSeconds(30);
    assertThat(c.tick(t3, false)).isFalse();
    assertThat(c.nextPassAt()).as("actif → inactif : inchangé").isEqualTo(t2.plus(FIRST));
    Instant t4 = START.plusSeconds(40);
    assertThat(c.tick(t4, true)).isFalse();
    assertThat(c.nextPassAt()).isEqualTo(t4.plus(FIRST));
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — un arrêt prolongé ne rattrape pas les passes manquées : une seule passe, la suivante interval plus tard")
  void longStallPlaysOnePass() {
    PurgeCadence c = cadence();
    Instant late = START.plus(Duration.ofDays(3));
    assertThat(c.tick(late, true)).isTrue();
    assertThat(c.tick(late.plusSeconds(1), true)).isFalse();
    assertThat(c.nextPassAt()).isEqualTo(late.plus(EVERY));
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — une passe jouée à l'échéance exacte repart de cet instant, sans dérive")
  void noDriftAtExactDeadline() {
    PurgeCadence c = cadence();
    Instant first = START.plus(FIRST);
    assertThat(c.tick(first, true)).isTrue();
    assertThat(c.tick(first, true)).as("pas de seconde passe au même instant").isFalse();
  }
}
