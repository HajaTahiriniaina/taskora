package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.in.UnusedFilesReport;
import com.taskora.board.application.port.in.UnusedFilesReport.Outcome;
import com.taskora.board.application.port.out.FileUsagePort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.StorageKeysReleased;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** SC-TRASH-024, SC-TRASH-025 — fichiers inutilisés : compte, garde-fous, messages. */
class ReleaseUnusedFilesServiceTest {
  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");

  private final FileUsagePort usages = mock(FileUsagePort.class);
  private final OutboxPort outbox = mock(OutboxPort.class);
  private final UnitOfWorkPort unitOfWork = mock(UnitOfWorkPort.class);
  private final ReleaseUnusedFilesService service =
      new ReleaseUnusedFilesService(usages, outbox, unitOfWork, Clock.fixed(NOW, ZoneOffset.UTC));

  @BeforeEach
  @SuppressWarnings("unchecked")
  void transaction() {
    doAnswer(i -> ((Supplier<?>) i.getArgument(0)).get())
        .when(unitOfWork)
        .inTransaction(any(Supplier.class));
  }

  private static String hex(int n) {
    return String.format("%032x", n);
  }

  private static List<String> keys(int count) {
    return IntStream.rangeClosed(1, count).mapToObj(n -> "2026/06/" + hex(n) + ".png").toList();
  }

  /** Les {@code n} premiers fichiers servent encore. */
  private void used(int n) {
    when(usages.stillUsed(anyCollection()))
        .thenReturn(
            IntStream.rangeClosed(1, n)
                .mapToObj(ReleaseUnusedFilesServiceTest::hex)
                .collect(Collectors.toSet()));
  }

  private List<StorageKeysReleased> released(int messages) {
    ArgumentCaptor<StorageKeysReleased> captor = ArgumentCaptor.forClass(StorageKeysReleased.class);
    verify(outbox, times(messages)).append(captor.capture());
    return captor.getAllValues();
  }

  @Test
  @DisplayName("SC-TRASH-024 — compter : total, utilisés, inutilisés ; rien n'est écrit")
  void countWritesNothing() {
    used(3);
    assertThat(service.count(keys(4)))
        .isEqualTo(new UnusedFilesReport(4, 3, 1, false, Outcome.COUNTED, 0));
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName("SC-TRASH-024 — compter au-delà de la moitié : confirmation annoncée")
  void countAnnouncesConfirmation() {
    used(1);
    assertThat(service.count(keys(3)).confirmationRequired()).isTrue();
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — supprimer : usages relus dans la transaction, puis un message des seules clés inutilisées, rattaché à aucun tableau")
  void release() {
    used(3);
    assertThat(service.release(keys(4), OptionalInt.empty()))
        .isEqualTo(new UnusedFilesReport(4, 3, 1, false, Outcome.RELEASED, 1));
    StorageKeysReleased message = released(1).getFirst();
    assertThat(message.keys()).containsExactly(keys(4).get(3));
    assertThat(message.occurredAt()).isEqualTo(NOW);
    assertThat(message.boardId()).isEqualTo(StorageKeysReleased.NO_BOARD);
    InOrder order = inOrder(unitOfWork, usages, outbox);
    order.verify(unitOfWork).inTransaction(any());
    order.verify(usages).stillUsed(anyCollection());
    order.verify(outbox).append(any(StorageKeysReleased.class));
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — fichier redevenu utilisé entre le comptage et la suppression : gardé")
  void usedAgainIsKept() {
    used(3);
    assertThat(service.count(keys(5)).unused()).isEqualTo(2);
    used(4);
    service.release(keys(5), OptionalInt.empty());
    assertThat(released(1).getFirst().keys()).containsExactly(keys(5).get(4));
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — aucun fichier connu de la base : refus sans confirmation, même pour un seul fichier")
  void unknownToDatabase() {
    used(0);
    assertThat(service.release(keys(1), OptionalInt.empty()))
        .isEqualTo(new UnusedFilesReport(1, 0, 1, true, Outcome.CONFIRMATION_REQUIRED, 0));
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName("SC-TRASH-025 — moitié pile : accepté ; un de plus : refus sans confirmation")
  void halfThreshold() {
    used(2);
    assertThat(service.release(keys(5), OptionalInt.empty()).outcome())
        .isEqualTo(Outcome.CONFIRMATION_REQUIRED);
    verifyNoInteractions(outbox);
    assertThat(service.release(keys(4), OptionalInt.empty()).outcome()).isEqualTo(Outcome.RELEASED);
  }

  @Test
  @DisplayName("SC-TRASH-025 — confirmation exacte : accepté ; autre nombre : refus")
  void confirmation() {
    used(1);
    assertThat(service.release(keys(4), OptionalInt.of(4)).outcome())
        .isEqualTo(Outcome.CONFIRMATION_MISMATCH);
    verifyNoInteractions(outbox);
    assertThat(service.release(keys(4), OptionalInt.of(3)).outcome()).isEqualTo(Outcome.RELEASED);
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — confirmation donnée sans être exigée : le nombre doit quand même être exact")
  void needlessConfirmationMustMatch() {
    used(3);
    assertThat(service.release(keys(4), OptionalInt.of(2)).outcome())
        .isEqualTo(Outcome.CONFIRMATION_MISMATCH);
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName(
      "SC-TRASH-025 — relance quand il ne reste rien à supprimer, ou liste vide : aucun message, aucun refus")
  void nothingLeft() {
    used(2);
    assertThat(service.release(keys(2), OptionalInt.of(3)))
        .isEqualTo(new UnusedFilesReport(2, 2, 0, false, Outcome.RELEASED, 0));
    assertThat(service.release(List.of(), OptionalInt.empty()))
        .isEqualTo(new UnusedFilesReport(0, 0, 0, false, Outcome.RELEASED, 0));
    verifyNoInteractions(outbox);
  }

  @Test
  @DisplayName("SC-TRASH-025 — 5 001 clés : deux messages, eventId distincts (contrat)")
  void splitMessages() {
    used(0);
    assertThat(service.release(keys(5_001), OptionalInt.of(5_001)).messages()).isEqualTo(2);
    List<StorageKeysReleased> messages = released(2);
    assertThat(messages.getFirst().keys()).hasSize(5_000);
    assertThat(messages.get(1).keys()).hasSize(1);
    assertThat(messages.getFirst().eventId()).isNotEqualTo(messages.get(1).eventId());
  }
}
