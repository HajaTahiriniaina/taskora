package com.taskora.notification.application.tx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.application.port.out.TransactionalWork;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.domain.model.EndpointHash;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * Abonnement en une transaction (N-ADR-2 point 2, EN7) éprouvé sur le cas d'utilisation avec des
 * doubles de ports : le rejeu après conflit d'insertion concurrente n'est pas reproductible par
 * HTTP sans point d'arrêt.
 */
class SubscribeTransactionsTest {
  private static final long USER = 9701L;
  private static final String ENDPOINT = "https://push.example.test/send/abc";
  private static final String P256DH = "p256dh-test";
  private static final String AUTH = "auth-test";
  private static final String DEVICE = "Firefox";
  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 16, 10, 30, 0);
  private static final int ID = 4242;

  private final AtomicInteger open = new AtomicInteger();
  private final UnitOfWorkPort unitOfWork = mock(UnitOfWorkPort.class);
  private final PushSubscriptionPort subscriptions = mock(PushSubscriptionPort.class);
  private final LegacyClockPort clock = mock(LegacyClockPort.class);
  private final SubscribeTransactions useCase =
      new SubscribeTransactions(unitOfWork, subscriptions, clock);
  private final String hash = EndpointHash.of(ENDPOINT);

  SubscribeTransactionsTest() {
    when(unitOfWork.inTransaction(any()))
        .thenAnswer(call -> {
          open.incrementAndGet();
          TransactionalWork<?> work = call.getArgument(0);
          return work.run();
        });
    when(clock.nowWall()).thenReturn(NOW);
    when(subscriptions.idOf(hash)).thenReturn(ID);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-T2 (N-ADR-2/EN7) empreinte connue : reattach vrai, aucun insert, identifiant"
          + " renvoyé, le tout dans une seule transaction")
  void knownHashReattachesWithoutInsert() {
    when(subscriptions.reattach(hash, USER, P256DH, AUTH, DEVICE)).thenReturn(true);

    int id = useCase.subscribe(USER, ENDPOINT, P256DH, AUTH, DEVICE);

    assertThat(id).isEqualTo(ID);
    assertThat(open).hasValue(1);
    verify(subscriptions, never())
        .insert(anyLong(), anyString(), anyString(), anyString(), anyString(), any(), any());
    verify(subscriptions, times(1)).reattach(hash, USER, P256DH, AUTH, DEVICE);
    verify(subscriptions).idOf(hash);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-T2 (N-ADR-2/EN7) empreinte inconnue, insert réussi : un seul reattach, insert avec"
          + " l'empreinte et l'heure murale, identifiant renvoyé")
  void unknownHashInserts() {
    when(subscriptions.reattach(hash, USER, P256DH, AUTH, DEVICE)).thenReturn(false);
    when(subscriptions.insert(USER, ENDPOINT, hash, P256DH, AUTH, DEVICE, NOW)).thenReturn(true);

    int id = useCase.subscribe(USER, ENDPOINT, P256DH, AUTH, DEVICE);

    assertThat(id).isEqualTo(ID);
    assertThat(open).hasValue(1);
    InOrder order = inOrder(subscriptions);
    order.verify(subscriptions).reattach(hash, USER, P256DH, AUTH, DEVICE);
    order.verify(subscriptions).insert(USER, ENDPOINT, hash, P256DH, AUTH, DEVICE, NOW);
    order.verify(subscriptions).idOf(hash);
    order.verifyNoMoreInteractions();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-T2 (N-ADR-2/EN7) insertion concurrente validée (insert faux) : reattach rejoué une"
          + " fois, identifiant renvoyé, jamais de second insert")
  void concurrentInsertReplaysReattachOnce() {
    when(subscriptions.reattach(hash, USER, P256DH, AUTH, DEVICE)).thenReturn(false, true);
    when(subscriptions.insert(USER, ENDPOINT, hash, P256DH, AUTH, DEVICE, NOW)).thenReturn(false);

    int id = useCase.subscribe(USER, ENDPOINT, P256DH, AUTH, DEVICE);

    assertThat(id).isEqualTo(ID);
    assertThat(open).hasValue(1);
    verify(subscriptions, times(2)).reattach(hash, USER, P256DH, AUTH, DEVICE);
    verify(subscriptions, times(1))
        .insert(anyLong(), anyString(), anyString(), anyString(), anyString(), any(), any());
    verify(subscriptions).idOf(hash);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-T2 (N-ADR-2/EN7) insert faux puis second reattach faux : IllegalStateException,"
          + " identifiant jamais lu")
  void replayStillAbsentFails() {
    when(subscriptions.reattach(hash, USER, P256DH, AUTH, DEVICE)).thenReturn(false, false);
    when(subscriptions.insert(USER, ENDPOINT, hash, P256DH, AUTH, DEVICE, NOW)).thenReturn(false);

    assertThatThrownBy(() -> useCase.subscribe(USER, ENDPOINT, P256DH, AUTH, DEVICE))
        .isExactlyInstanceOf(IllegalStateException.class);

    verify(subscriptions, times(2)).reattach(hash, USER, P256DH, AUTH, DEVICE);
    verify(subscriptions, times(1))
        .insert(anyLong(), anyString(), anyString(), anyString(), anyString(), any(), any());
    verify(subscriptions, never()).idOf(anyString());
  }

  @Test
  @DisplayName("SC-NOTIF-T2 (N-ADR-2/EN7) appareil absent (null) accepté et transmis tel quel")
  void nullDeviceIsForwarded() {
    when(subscriptions.reattach(hash, USER, P256DH, AUTH, null)).thenReturn(false);
    when(subscriptions.insert(USER, ENDPOINT, hash, P256DH, AUTH, null, NOW)).thenReturn(true);

    int id = useCase.subscribe(USER, ENDPOINT, P256DH, AUTH, null);

    assertThat(id).isEqualTo(ID);
    verify(subscriptions).reattach(eqHash(), anyLong(), anyString(), anyString(), isNull());
    verify(subscriptions)
        .insert(anyLong(), anyString(), anyString(), anyString(), anyString(), isNull(), any());
  }

  private String eqHash() {
    return org.mockito.ArgumentMatchers.eq(hash);
  }
}
