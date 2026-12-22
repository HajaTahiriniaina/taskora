package com.taskora.notification.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskora.notification.application.port.out.NotificationCommandPort;
import com.taskora.notification.application.port.out.NotificationQueryPort;
import com.taskora.notification.domain.exception.ResourceNotFoundException;
import com.taskora.notification.domain.model.NotificationRow;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * Notification supprimée par un autre écrivain entre le SELECT et l'UPDATE du marquage (N-ADR-11
 * point 5, ordre de travail T1 §6) : non reproductible sans point d'arrêt par HTTP, donc éprouvé
 * sur le cas d'utilisation avec des doubles de ports. La traduction de {@link
 * ResourceNotFoundException} en 404 « Ressource introuvable. » est couverte par les IT de T1.
 */
class NotificationServiceVanishedRowTest {
  private static final long BOB = 9601L;
  private static final int ID = 90001;

  private final NotificationQueryPort queries = mock(NotificationQueryPort.class);
  private final NotificationCommandPort commands = mock(NotificationCommandPort.class);
  private final NotificationService service =
      new NotificationService(queries, commands, ZoneId.of("Europe/Paris"));

  @Test
  @DisplayName(
      "SC-NOTIF-004 ligne lue par le SELECT puis absente à l'UPDATE : ResourceNotFoundException"
          + " (404), aucune représentation construite ni autre écriture")
  void deletedBetweenSelectAndUpdate() {
    NotificationRow row = mock(NotificationRow.class);
    when(queries.findOwn(ID, BOB)).thenReturn(Optional.of(row));
    when(commands.markRead(ID, BOB)).thenReturn(false);

    assertThatThrownBy(() -> service.markRead(BOB, ID))
        .isExactlyInstanceOf(ResourceNotFoundException.class);

    InOrder order = inOrder(queries, commands);
    order.verify(queries).findOwn(ID, BOB);
    order.verify(commands).markRead(ID, BOB);
    order.verifyNoMoreInteractions();
    verify(commands, never()).markAllRead(anyLong());
    verify(commands, never()).delete(anyInt(), anyLong());
    assertThat(org.mockito.Mockito.mockingDetails(row).getInvocations()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-004 ligne absente dès le SELECT : ResourceNotFoundException, aucun UPDATE")
  void absentAtSelect() {
    when(queries.findOwn(ID, BOB)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.markRead(BOB, ID))
        .isExactlyInstanceOf(ResourceNotFoundException.class);

    verify(commands, never()).markRead(anyInt(), anyLong());
  }
}
