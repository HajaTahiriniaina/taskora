package com.taskora.notification.application.tx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.notification.application.port.out.DirectoryPort;
import com.taskora.notification.application.port.out.EventReceiptPort;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.NotificationCreationPort;
import com.taskora.notification.application.port.out.PushDeliveryEnqueuePort;
import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.application.port.out.TransactionalWork;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.application.port.out.VapidConfigPort;
import com.taskora.notification.domain.model.NotificationRequestedRules;
import com.taskora.notification.domain.model.NotificationType;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** SC-NOTIF-002, 027, 028 — cas d'utilisation de création, ports sortants simulés. */
class CreateNotificationsRulesTest {
  private static final LocalDateTime WALL = LocalDateTime.of(2026, 12, 20, 11, 15, 30);
  private static final String EVENT = "3f2c1a7e-9b4d-4e6f-8a1c-2d5e7f9a0b1c";

  private final List<String> journal = new ArrayList<>();
  private final EventReceiptPort receipts = mock(EventReceiptPort.class, this::note);
  private final DirectoryPort directory = mock(DirectoryPort.class, this::note);
  private final NotificationCreationPort notifications =
      mock(NotificationCreationPort.class, this::note);
  private final PushDeliveryEnqueuePort queue = mock(PushDeliveryEnqueuePort.class, this::note);
  private final VapidConfigPort vapid = mock(VapidConfigPort.class);
  private final PushWakeUpPort wakeUp = mock(PushWakeUpPort.class, this::note);
  private final LegacyClockPort clock = mock(LegacyClockPort.class);
  private final UnitOfWorkPort unitOfWork =
      new UnitOfWorkPort() {
        @Override
        public <T> T inTransaction(TransactionalWork<T> work) {
          journal.add("begin");
          T result = work.run();
          journal.add("commit");
          return result;
        }
      };

  private Object note(org.mockito.invocation.InvocationOnMock invocation) throws Throwable {
    journal.add(invocation.getMethod().getName());
    return Mockito.RETURNS_DEFAULTS.answer(invocation);
  }

  private CreateNotificationsTransactions useCase() {
    return new CreateNotificationsTransactions(
        unitOfWork, receipts, directory, notifications, queue, vapid, wakeUp, clock);
  }

  @BeforeEach
  void world() {
    when(clock.nowWall()).thenReturn(WALL);
    when(vapid.configured()).thenReturn(true);
    when(receipts.record(EVENT, "NotificationRequested", WALL))
        .thenAnswer(invocation -> {
          journal.add("record");
          return true;
        });
    when(directory.boardTitle(7)).thenReturn(Optional.of("Alpha"));
    when(directory.cardExists(8)).thenReturn(true);
    when(directory.existingUsers(any())).thenReturn(Set.of(1L, 2L, 3L));
    journal.clear();
  }

  private static NotificationRequestedRules.Accepted request(Long board, Long card, Long... to) {
    return new NotificationRequestedRules.Accepted(
        EVENT, NotificationType.CARD_MOVED, 1L, List.of(to), "m", board, card);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-002 reçu en premier, acteur exclu, doublons retirés, inconnu ignoré, réveil après"
          + " validation")
  void nominal() {
    int created = useCase().create(request(7L, 8L, 3L, 1L, 2L, 3L, 99L));

    assertThat(created).isEqualTo(2);
    assertThat(journal.indexOf("begin")).isZero();
    assertThat(journal.get(1)).isEqualTo("record");
    assertThat(journal).containsSubsequence("insertAll", "commit", "wakeUp");
    assertThat(journal).containsSubsequence("enqueue", "commit");
    Mockito.verify(notifications)
        .insertAll(NotificationType.CARD_MOVED, "m", 1L, List.of(3L, 2L), 7L, 8L, WALL);
    Mockito.verify(queue)
        .enqueue(
            List.of(3L, 2L),
            "{\"title\":\"Alpha\",\"body\":\"m\",\"url\":\"/boards/7?card=8\",\"tag\":\"card-8\",\"type\":\"card_moved\"}");
  }

  @Test
  @DisplayName("SC-NOTIF-027 reçu déjà présent : 0, ni lecture, ni écriture, ni file")
  void alreadyReceived() {
    when(receipts.record(EVENT, "NotificationRequested", WALL)).thenReturn(false);

    assertThat(useCase().create(request(7L, 8L, 2L))).isZero();

    verifyNoInteractions(directory, notifications, queue);
  }

  @Test
  @DisplayName("SC-NOTIF-026 tableau ou carte disparu : 0, reçu validé, aucune écriture")
  void vanishedParent() {
    when(directory.boardTitle(anyLong())).thenReturn(Optional.empty());

    assertThat(useCase().create(request(7L, 8L, 2L))).isZero();

    assertThat(journal).containsSubsequence("record", "commit");
    verifyNoInteractions(notifications, queue);
  }

  @Test
  @DisplayName("SC-NOTIF-002 VAPID non configuré : notifications sans file")
  void vapidOff() {
    when(vapid.configured()).thenReturn(false);

    assertThat(useCase().create(request(null, null, 2L))).isEqualTo(1);

    verifyNoInteractions(queue);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-028 échec d'insertion (parent supprimé, 1452) : erreur propagée, aucun réveil")
  void failureDoesNotWakeUp() {
    doThrow(new IllegalStateException("1452"))
        .when(notifications)
        .insertAll(any(), any(), any(), any(), any(), any(), any());

    assertThatThrownBy(() -> useCase().create(request(7L, 8L, 2L)))
        .isInstanceOf(IllegalStateException.class);

    verifyNoInteractions(queue, wakeUp);
  }
}
