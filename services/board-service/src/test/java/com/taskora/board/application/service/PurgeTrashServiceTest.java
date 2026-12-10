package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashAccessView;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.exception.BoardDomainException;
import com.taskora.board.domain.exception.BoardInTrashException;
import com.taskora.board.domain.exception.ForbiddenException;
import com.taskora.board.domain.exception.NotInTrashException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * SC-TRASH-005, 006, 016 (cas d'utilisation, ports sortants simulés) — ordre des contrôles de
 * B-ADR-17 point 2 : élément absent, non membre ou pas lui-même dans la corbeille → 404 « pas dans
 * la corbeille » ; tableau dans la corbeille (carte, liste) → « Ce tableau est dans la corbeille. »
 * ; rôle {@code member} → 403 ; sinon purge en mode {@code USER}. Jamais de purge sur un refus.
 */
class PurgeTrashServiceTest {
  private static final String ELEMENT_NOT_IN_TRASH = "Cet élément n’est pas dans la corbeille.";
  private static final String ADMIN_ONLY =
      "Seuls les administrateurs du tableau peuvent supprimer définitivement.";
  private static final String OWNER_ONLY =
      "Seul le propriétaire du tableau peut le restaurer ou le supprimer.";
  private static final UserId CALLER = new UserId(7);
  private static final BoardId BOARD = new BoardId(11);
  private static final LocalDateTime BOUND = LocalDateTime.parse("2026-10-28T11:00:00");

  private TrashAccessQueryPort access;
  private TrashPurger purger;
  private PurgeTrashService service;

  @BeforeEach
  void setUp() {
    access = mock(TrashAccessQueryPort.class);
    purger = mock(TrashPurger.class);
    TrashClockPort clock = mock(TrashClockPort.class);
    when(clock.purgeBound()).thenReturn(BOUND);
    when(purger.purge(any(), anyInt(), any(), any(), any(), any()))
        .thenReturn(Optional.of(new TrashPurger.Purged(0, 0, 0, 0)));
    service = new PurgeTrashService(access, purger, clock);
  }

  private static TrashAccessView view(
      boolean present, boolean trashed, boolean boardTrashed, Role role) {
    return new TrashAccessView(present, trashed, present ? BOARD : null, boardTrashed, role);
  }

  private static void assertRefusal(
      Throwable t, Class<? extends BoardDomainException> type, String message) {
    assertThat(t).isInstanceOf(type).hasMessage(message);
  }

  private void assertNoPurge() {
    verify(purger, never()).purge(any(), anyInt(), any(), any(), any(), any());
  }

  /** Les trois natures partagent la même politique d'accès. */
  private enum Kind {
    CARD {
      void stub(TrashAccessQueryPort a, TrashAccessView v) {
        when(a.card(any(), any())).thenReturn(v);
      }

      Throwable run(PurgeTrashService s) {
        return catchThrowable(() -> s.purgeCard(CALLER, new CardId(21)));
      }
    },
    LIST {
      void stub(TrashAccessQueryPort a, TrashAccessView v) {
        when(a.list(any(), any())).thenReturn(v);
      }

      Throwable run(PurgeTrashService s) {
        return catchThrowable(() -> s.purgeList(CALLER, new ListId(21)));
      }
    };

    abstract void stub(TrashAccessQueryPort a, TrashAccessView v);

    abstract Throwable run(PurgeTrashService s);
  }

  @ParameterizedTest
  @EnumSource(Kind.class)
  @DisplayName(
      "SC-TRASH-005 — carte ou liste absente : 404 « pas dans la corbeille », aucune purge")
  void missing(Kind kind) {
    kind.stub(access, view(false, false, false, null));
    assertRefusal(kind.run(service), BoardDomainException.class, ELEMENT_NOT_IN_TRASH);
    assertNoPurge();
  }

  @ParameterizedTest
  @EnumSource(Kind.class)
  @DisplayName(
      "SC-TRASH-005 — non-membre : même 404 qu'un élément absent, même pour un élément dans la corbeille")
  void nonMember(Kind kind) {
    kind.stub(access, view(true, true, false, null));
    assertRefusal(kind.run(service), BoardDomainException.class, ELEMENT_NOT_IN_TRASH);
    assertNoPurge();
  }

  @ParameterizedTest
  @EnumSource(Kind.class)
  @DisplayName(
      "SC-TRASH-005 — élément vivant : 404 « pas dans la corbeille » avant tout contrôle de rôle")
  void notItselfInTrash(Kind kind) {
    kind.stub(access, view(true, false, false, Role.MEMBER));
    assertRefusal(kind.run(service), BoardDomainException.class, ELEMENT_NOT_IN_TRASH);
    assertNoPurge();
  }

  @ParameterizedTest
  @EnumSource(Kind.class)
  @DisplayName(
      "SC-TRASH-005 — élément dans la corbeille d'un tableau dans la corbeille : « Ce tableau est dans la corbeille. » avant le contrôle de rôle")
  void boardInTrash(Kind kind) {
    kind.stub(access, view(true, true, true, Role.MEMBER));
    assertRefusal(kind.run(service), BoardInTrashException.class, BoardInTrashException.MESSAGE);
    assertNoPurge();
  }

  @ParameterizedTest
  @EnumSource(Kind.class)
  @DisplayName("SC-TRASH-005 — membre simple : 403 « Seuls les administrateurs… », aucune purge")
  void memberForbidden(Kind kind) {
    kind.stub(access, view(true, true, false, Role.MEMBER));
    assertRefusal(kind.run(service), ForbiddenException.class, ADMIN_ONLY);
    assertNoPurge();
  }

  @ParameterizedTest
  @EnumSource(
      value = Role.class,
      names = {"OWNER", "ADMIN"})
  @DisplayName(
      "SC-TRASH-005 — owner et admin : carte purgée en mode USER avec l'appelant pour acteur")
  void managersPurgeCard(Role role) {
    when(access.card(any(), any())).thenReturn(view(true, true, false, role));
    service.purgeCard(CALLER, new CardId(21));
    verify(purger)
        .purge(
            eq(PurgeTarget.CARD),
            eq(21),
            eq(PurgeMode.USER),
            eq(PurgeTrigger.USER),
            eq(CALLER),
            any());
  }

  @ParameterizedTest
  @EnumSource(
      value = Role.class,
      names = {"OWNER", "ADMIN"})
  @DisplayName("SC-TRASH-005 — owner et admin : liste purgée en mode USER")
  void managersPurgeList(Role role) {
    when(access.list(any(), any())).thenReturn(view(true, true, false, role));
    service.purgeList(CALLER, new ListId(21));
    verify(purger)
        .purge(
            eq(PurgeTarget.LIST),
            eq(21),
            eq(PurgeMode.USER),
            eq(PurgeTrigger.USER),
            eq(CALLER),
            any());
  }

  @Test
  @DisplayName(
      "SC-TRASH-005 — la purge perdue en course (restaurée ou déjà supprimée entre le contrôle et le verrou) : 404 « pas dans la corbeille »")
  void lostRace() {
    when(access.card(any(), any())).thenReturn(view(true, true, false, Role.OWNER));
    when(purger.purge(any(), anyInt(), any(), any(), any(), any())).thenReturn(Optional.empty());
    assertRefusal(
        catchThrowable(() -> service.purgeCard(CALLER, new CardId(21))),
        BoardDomainException.class,
        ELEMENT_NOT_IN_TRASH);
  }

  // ------------------------------------------------------------------ tableau

  private void boardView(Consumer<TrashAccessQueryPort> stub) {
    stub.accept(access);
  }

  @Test
  @DisplayName(
      "SC-TRASH-006 — tableau absent, non-membre ou vivant : 404 « Ce tableau n’est pas dans la corbeille. »")
  void boardNotInTrash() {
    boardView(a -> when(a.board(any(), any())).thenReturn(view(false, false, false, null)));
    assertRefusal(
        catchThrowable(() -> service.purgeBoard(CALLER, BOARD)),
        NotInTrashException.class,
        NotInTrashException.MESSAGE);
    boardView(a -> when(a.board(any(), any())).thenReturn(view(true, true, true, null)));
    assertRefusal(
        catchThrowable(() -> service.purgeBoard(CALLER, BOARD)),
        NotInTrashException.class,
        NotInTrashException.MESSAGE);
    boardView(a -> when(a.board(any(), any())).thenReturn(view(true, false, false, Role.OWNER)));
    assertRefusal(
        catchThrowable(() -> service.purgeBoard(CALLER, BOARD)),
        NotInTrashException.class,
        NotInTrashException.MESSAGE);
    assertNoPurge();
  }

  @ParameterizedTest
  @EnumSource(
      value = Role.class,
      names = {"ADMIN", "MEMBER"})
  @DisplayName(
      "SC-TRASH-006 — seul le propriétaire supprime un tableau : un admin reçoit aussi 403 « Seul le propriétaire… »")
  void onlyOwnerPurgesBoard(Role role) {
    when(access.board(any(), any())).thenReturn(view(true, true, true, role));
    assertRefusal(
        catchThrowable(() -> service.purgeBoard(CALLER, BOARD)),
        ForbiddenException.class,
        OWNER_ONLY);
    assertNoPurge();
  }

  @Test
  @DisplayName("SC-TRASH-006 — le propriétaire purge le tableau de la corbeille en mode USER")
  void ownerPurgesBoard() {
    when(access.board(any(), any())).thenReturn(view(true, true, true, Role.OWNER));
    service.purgeBoard(CALLER, BOARD);
    verify(purger)
        .purge(
            eq(PurgeTarget.BOARD),
            eq(11),
            eq(PurgeMode.USER),
            eq(PurgeTrigger.USER),
            eq(CALLER),
            any());
  }
}
