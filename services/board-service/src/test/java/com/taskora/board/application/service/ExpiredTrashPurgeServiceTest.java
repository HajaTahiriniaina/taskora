package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.in.TrashPurgePassReport;
import com.taskora.board.application.port.in.TrashPurgePassReport.Outcome;
import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import com.taskora.board.application.port.out.PurgeLockPort;
import com.taskora.board.application.port.out.PurgeSwitchState;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.application.port.out.TrashPurgeSwitchPort;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;

/**
 * SC-TRASH-008 et SC-TRASH-012 (cas d'utilisation, ports sortants simulés) — une passe : état
 * effectif (autorisation locale puis interrupteur), verrou d'instance puis verrou nommé,
 * interrupteur relu après les verrous, tableaux puis listes puis cartes par lots de 100 par id
 * croissant, une transaction par élément (le cœur), échec d'un élément compté sans arrêter la
 * passe, verrous toujours libérés.
 */
class ExpiredTrashPurgeServiceTest {
  private static final LocalDateTime BOUND = LocalDateTime.parse("2026-10-28T11:00:00");

  private TrashPurgeSwitchPort purgeSwitch;
  private PurgeLockPort locks;
  private ExpiredTrashQueryPort expired;
  private TrashPurger purger;
  private TrashClockPort clock;

  @BeforeEach
  void setUp() {
    purgeSwitch = mock(TrashPurgeSwitchPort.class);
    locks = mock(PurgeLockPort.class);
    expired = mock(ExpiredTrashQueryPort.class);
    purger = mock(TrashPurger.class);
    clock = mock(TrashClockPort.class);
    when(clock.purgeBound()).thenReturn(BOUND);
    when(clock.now()).thenReturn(Instant.parse("2026-11-27T10:00:00Z"));
    when(purgeSwitch.read()).thenReturn(PurgeSwitchState.BOARD);
    when(locks.tryAcquireInstance()).thenReturn(true);
    when(locks.tryAcquireGlobal()).thenReturn(true);
    when(locks.stillHeld()).thenReturn(true);
    when(expired.expiredBoards(any(), anyInt(), anyInt())).thenReturn(List.of());
    when(expired.expiredLists(any(), anyInt(), anyInt())).thenReturn(List.of());
    when(expired.expiredCards(any(), anyInt(), anyInt())).thenReturn(List.of());
    when(purger.purge(any(), anyInt(), any(), any(), any(), any()))
        .thenReturn(Optional.of(new TrashPurger.Purged(0, 0, 0, 0)));
  }

  private ExpiredTrashPurgeService service(boolean enabled) {
    return new ExpiredTrashPurgeService(enabled, purgeSwitch, locks, expired, purger, clock);
  }

  private void assertNoPurgeAndNoLock() {
    verify(purger, never()).purge(any(), anyInt(), any(), any(), any(), any());
    verifyNoInteractions(locks);
  }

  // ------------------------------------------------------------------ passes sautées

  @Test
  @DisplayName(
      "SC-TRASH-012 — autorisation locale absente : passe sautée « disabled », ni verrou ni lecture de l'interrupteur")
  void disabled() {
    TrashPurgePassReport r = service(false).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("disabled");
    assertNoPurgeAndNoLock();
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({"API,switch-off", "NONE,switch-off", "UNREADABLE,switch-unreadable"})
  @DisplayName(
      "SC-TRASH-012 — interrupteur sur api, none ou illisible : passe sautée avec la raison, ni verrou ni purge")
  void switchOff(PurgeSwitchState state, String reason) {
    when(purgeSwitch.read()).thenReturn(state);
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo(reason);
    assertNoPurgeAndNoLock();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — verrou d'instance pris ailleurs : passe sautée « instance-lock », verrou nommé jamais tenté")
  void instanceLockHeld() {
    when(locks.tryAcquireInstance()).thenReturn(false);
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("instance-lock");
    verify(locks, never()).tryAcquireGlobal();
    verify(purger, never()).purge(any(), anyInt(), any(), any(), any(), any());
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — verrou nommé pris par Symfony : passe sautée « global-lock » et verrou d'instance libéré")
  void globalLockHeld() {
    when(locks.tryAcquireGlobal()).thenReturn(false);
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("global-lock");
    verify(locks).release();
    verify(purger, never()).purge(any(), anyInt(), any(), any(), any(), any());
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — interrupteur relu après les verrous : passé sur api entre-temps, rien n'est purgé et les verrous sont libérés")
  void switchRereadAfterLocks() {
    when(purgeSwitch.read()).thenReturn(PurgeSwitchState.BOARD, PurgeSwitchState.API);
    when(expired.expiredCards(any(), anyInt(), anyInt())).thenReturn(List.of(1));
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.SKIPPED);
    assertThat(r.reason()).isEqualTo("switch-off");
    verify(purger, never()).purge(any(), anyInt(), any(), any(), any(), any());
    verify(locks).release();
  }

  @Test
  @DisplayName(
      "SC-TRASH-012 — les verrous sont pris dans l'ordre : instance, puis nommé, puis relecture de l'interrupteur")
  void lockOrder() {
    service(true).runPass();
    InOrder order = inOrder(purgeSwitch, locks);
    order.verify(purgeSwitch).read();
    order.verify(locks).tryAcquireInstance();
    order.verify(locks).tryAcquireGlobal();
    order.verify(purgeSwitch).read();
    order.verify(locks).release();
  }

  // ------------------------------------------------------------------ passe jouée

  private static List<Integer> ids(int from, int count) {
    return IntStream.range(from, from + count).boxed().toList();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — tableaux, puis listes, puis cartes ; chaque élément purgé en mode SCHEDULE, déclencheur schedule, sans acteur, avec le seuil de l'horloge")
  void order() {
    when(expired.expiredBoards(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(5));
    when(expired.expiredLists(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(6));
    when(expired.expiredCards(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(7));
    when(purger.purge(eq(PurgeTarget.BOARD), eq(5), any(), any(), any(), any()))
        .thenReturn(Optional.of(new TrashPurger.Purged(1, 2, 3, 1)));
    when(purger.purge(eq(PurgeTarget.LIST), eq(6), any(), any(), any(), any()))
        .thenReturn(Optional.of(new TrashPurger.Purged(0, 4, 2, 1)));
    when(purger.purge(eq(PurgeTarget.CARD), eq(7), any(), any(), any(), any()))
        .thenReturn(Optional.of(new TrashPurger.Purged(0, 0, 1, 1)));
    TrashPurgePassReport r = service(true).runPass();
    InOrder order = inOrder(purger);
    order
        .verify(purger)
        .purge(PurgeTarget.BOARD, 5, PurgeMode.SCHEDULE, PurgeTrigger.SCHEDULE, null, BOUND);
    order
        .verify(purger)
        .purge(PurgeTarget.LIST, 6, PurgeMode.SCHEDULE, PurgeTrigger.SCHEDULE, null, BOUND);
    order
        .verify(purger)
        .purge(PurgeTarget.CARD, 7, PurgeMode.SCHEDULE, PurgeTrigger.SCHEDULE, null, BOUND);
    assertThat(r.outcome()).isEqualTo(Outcome.EXECUTED);
    assertThat(r.boards()).isEqualTo(1);
    assertThat(r.lists()).isEqualTo(1);
    assertThat(r.cards()).isEqualTo(1);
    assertThat(r.keys()).isEqualTo(6);
    assertThat(r.messages()).isEqualTo(3);
    assertThat(r.failedItems()).isZero();
    assertThat(r.interrupted()).isFalse();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — lots de 100 par id croissant, à partir du dernier id vu : 250 cartes en trois lots")
  void batches() {
    when(expired.expiredCards(eq(BOUND), eq(0), eq(100))).thenReturn(ids(1, 100));
    when(expired.expiredCards(eq(BOUND), eq(100), eq(100))).thenReturn(ids(101, 100));
    when(expired.expiredCards(eq(BOUND), eq(200), eq(100))).thenReturn(ids(201, 50));
    when(expired.expiredCards(eq(BOUND), eq(250), eq(100))).thenReturn(List.of());
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.cards()).isEqualTo(250);
    verify(purger, times(250)).purge(eq(PurgeTarget.CARD), anyInt(), any(), any(), any(), any());
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — élément restauré ou supprimé entre la sélection et le verrou : ignoré, ni compté ni en échec")
  void vanishedItemSkipped() {
    when(expired.expiredCards(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(1, 2));
    when(purger.purge(eq(PurgeTarget.CARD), eq(1), any(), any(), any(), any()))
        .thenReturn(Optional.empty());
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.cards()).isEqualTo(1);
    assertThat(r.failedItems()).isZero();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — l'échec d'un élément (exception) est compté, la passe continue avec les suivants")
  void failureCountedAndPassContinues() {
    when(expired.expiredCards(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(1, 2, 3));
    when(purger.purge(eq(PurgeTarget.CARD), eq(2), any(), any(), any(), any()))
        .thenThrow(new IllegalStateException("panne"));
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.EXECUTED);
    assertThat(r.cards()).isEqualTo(2);
    assertThat(r.failedItems()).isEqualTo(1);
    verify(purger).purge(eq(PurgeTarget.CARD), eq(3), any(), any(), any(), any());
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — verrou perdu en cours de passe : arrêt propre, interrupted=true, le reste n'est pas purgé")
  void lockLostInterrupts() {
    when(expired.expiredCards(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(1, 2, 3));
    when(locks.stillHeld()).thenReturn(true, false);
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.interrupted()).isTrue();
    assertThat(r.cards()).isLessThan(3);
    verify(locks).release();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — interrupteur passé sur api pendant la passe : arrêt propre entre deux éléments, interrupted=true")
  void switchFlippedInterrupts() {
    when(expired.expiredCards(eq(BOUND), eq(0), eq(100))).thenReturn(List.of(1, 2, 3));
    when(purgeSwitch.read())
        .thenReturn(PurgeSwitchState.BOARD, PurgeSwitchState.BOARD, PurgeSwitchState.API);
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.interrupted()).isTrue();
    assertThat(r.cards()).isLessThan(3);
    verify(locks).release();
  }

  @Test
  @DisplayName(
      "SC-TRASH-008 — erreur de la sélection : passe en échec (outcome FAILED), verrous libérés, jamais d'exception")
  void selectionFailure() {
    when(expired.expiredBoards(any(), anyInt(), anyInt()))
        .thenThrow(new IllegalStateException("panne"));
    TrashPurgePassReport r = service(true).runPass();
    assertThat(r.outcome()).isEqualTo(Outcome.FAILED);
    verify(locks).release();
  }

  @Test
  @DisplayName("SC-TRASH-008 — les verrous sont libérés après une passe normale")
  void locksReleased() {
    service(true).runPass();
    verify(locks).release();
  }
}
