package com.taskora.board.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskora.board.application.port.in.BoardCopyView;
import com.taskora.board.application.port.in.BoardView;
import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.BoardCopyReadPort;
import com.taskora.board.application.port.out.BoardReadModelPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.BoardCopyBusyException;
import com.taskora.board.domain.exception.BoardNotFoundException;
import com.taskora.board.domain.exception.BoardTooLargeToCopyException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.Role;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessView;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * SC-MOB-031, SC-MOB-034 (unitaire) — copies simultanées bornées : accès avant la place, attente
 * bornée en nombre et en durée, place toujours rendue, tableau trop volumineux jamais chargé,
 * livraison hors transaction.
 */
@Timeout(30)
class BoardCopyServiceTest {
  private static final UserId CARLA = new UserId(3);
  private static final UserId NADIA = new UserId(5);
  private static final BoardId BOARD = new BoardId(7);
  private static final long MAX_BYTES = 1_000;

  private final BoardAccessQueryPort access = mock(BoardAccessQueryPort.class);
  private final BoardReadModelPort boards = mock(BoardReadModelPort.class);
  private final BoardCopyReadPort cards = mock(BoardCopyReadPort.class);
  private final BoardView board = mock(BoardView.class);
  private final CardDetailView card = mock(CardDetailView.class);
  private final ThreadLocal<Boolean> open = ThreadLocal.withInitial(() -> false);
  private final AtomicInteger transactions = new AtomicInteger();
  private final ExecutorService pool = Executors.newCachedThreadPool();
  private final CountDownLatch release = new CountDownLatch(1);

  private final UnitOfWorkPort unitOfWork =
      new UnitOfWorkPort() {
        @Override
        public <T> T inTransaction(Supplier<T> work) {
          transactions.incrementAndGet();
          open.set(true);
          try {
            return work.get();
          } finally {
            open.set(false);
          }
        }
      };

  @BeforeEach
  void data() {
    when(access.load(BOARD, CARLA)).thenReturn(new BoardAccessView(BOARD, true, null, Role.MEMBER));
    when(access.load(BOARD, NADIA)).thenReturn(BoardAccessView.missing(BOARD));
    when(boards.board(BOARD, CARLA)).thenReturn(board);
    when(cards.weight(BOARD)).thenReturn(MAX_BYTES);
    when(cards.openCards(BOARD)).thenReturn(List.of(card));
  }

  @AfterEach
  void stop() {
    release.countDown();
    pool.shutdownNow();
  }

  private BoardCopyService service(int places, int waiting, Duration maxWait) {
    return new BoardCopyService(
        unitOfWork,
        access,
        boards,
        cards,
        new BoardCopyLimits(places, waiting, maxWait, MAX_BYTES));
  }

  /** Occupe une place jusqu'à {@link #release}. */
  private Future<?> occupy(BoardCopyService service) throws InterruptedException {
    CountDownLatch taken = new CountDownLatch(1);
    Future<?> running =
        pool.submit(() ->
            service.copy(
                CARLA,
                BOARD,
                copy -> {
                  taken.countDown();
                  await(release);
                }));
    assertThat(taken.await(10, TimeUnit.SECONDS)).isTrue();
    return running;
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  @DisplayName("SC-MOB-034 — tableau et cartes lus dans une seule transaction, livrés après elle")
  void readsOnceAndDeliversOutsideTheTransaction() {
    List<BoardCopyView> delivered = new ArrayList<>();
    when(cards.openCards(BOARD))
        .thenAnswer(call -> {
          assertThat(open.get()).isTrue();
          assertThat(transactions).hasValue(2);
          return List.of(card);
        });
    when(boards.board(BOARD, CARLA))
        .thenAnswer(call -> {
          assertThat(transactions).hasValue(2);
          return board;
        });

    service(1, 0, Duration.ZERO)
        .copy(
            CARLA,
            BOARD,
            copy -> {
              assertThat(open.get()).as("livraison hors transaction").isFalse();
              delivered.add(copy);
            });

    assertThat(delivered).containsExactly(new BoardCopyView(board, List.of(card)));
  }

  @Test
  @DisplayName("SC-MOB-031 — l'accès est refusé avant toute attente, même quand tout est occupé")
  void accessComesBeforeThePlace() throws InterruptedException {
    BoardCopyService service = service(1, 0, Duration.ZERO);
    occupy(service);

    assertThatThrownBy(() -> service.copy(NADIA, BOARD, copy -> {}))
        .isInstanceOf(BoardNotFoundException.class);
  }

  @Test
  @DisplayName("SC-MOB-031 — accès perdu pendant l'attente : refusé dans la transaction de lecture")
  void accessIsCheckedAgainInTheReadingTransaction() {
    when(access.load(BOARD, CARLA))
        .thenReturn(new BoardAccessView(BOARD, true, null, Role.MEMBER))
        .thenReturn(BoardAccessView.missing(BOARD));

    assertThatThrownBy(() -> service(1, 0, Duration.ZERO).copy(CARLA, BOARD, copy -> {}))
        .isInstanceOf(BoardNotFoundException.class);
    verifyNoInteractions(boards, cards);
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — file pleine : refus immédiat ; attente trop longue : refus à l'échéance")
  void busy() throws Exception {
    BoardCopyService full = service(1, 0, Duration.ofMinutes(5));
    occupy(full);
    assertThatThrownBy(() -> full.copy(CARLA, BOARD, copy -> {}))
        .isInstanceOf(BoardCopyBusyException.class);

    BoardCopyService slow = service(1, 1, Duration.ofMillis(50));
    occupy(slow);
    assertThatThrownBy(() -> slow.copy(CARLA, BOARD, copy -> {}))
        .isInstanceOf(BoardCopyBusyException.class);
    assertThatThrownBy(() -> slow.copy(CARLA, BOARD, copy -> {}))
        .as("la place dans la file est rendue")
        .isInstanceOf(BoardCopyBusyException.class);
  }

  @Test
  @DisplayName("SC-MOB-034 — jamais plus de copies à la fois que de places ; les autres attendent")
  void neverMoreThanThePlaces() throws Exception {
    BoardCopyService service = service(2, 20, Duration.ofSeconds(20));
    AtomicInteger now = new AtomicInteger();
    AtomicInteger most = new AtomicInteger();
    List<Future<?>> copies = new ArrayList<>();
    for (int i = 0; i < 12; i++) {
      copies.add(
          pool.submit(() ->
              service.copy(
                  CARLA,
                  BOARD,
                  copy -> {
                    most.accumulateAndGet(now.incrementAndGet(), Math::max);
                    sleep();
                    now.decrementAndGet();
                  })));
    }
    for (Future<?> copy : copies) {
      copy.get(20, TimeUnit.SECONDS);
    }
    assertThat(most).hasValue(2);
  }

  private static void sleep() {
    try {
      Thread.sleep(20);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  @DisplayName("SC-MOB-034 — la place est rendue quand la lecture ou l'envoi échoue")
  void placeIsReleasedOnFailure() {
    BoardCopyService service = service(1, 0, Duration.ZERO);
    when(cards.openCards(BOARD)).thenThrow(new IllegalStateException("lecture"));
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> service.copy(CARLA, BOARD, copy -> {})).hasMessage("lecture");
    }
    doReturn(List.of(card)).when(cards).openCards(BOARD);
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() ->
              service.copy(
                  CARLA,
                  BOARD,
                  copy -> {
                    throw new IllegalStateException("envoi");
                  }))
          .hasMessage("envoi");
    }
  }

  @Test
  @DisplayName("SC-MOB-034 — tableau trop volumineux : refusé sans charger une seule carte")
  void tooLarge() {
    when(cards.weight(BOARD)).thenReturn(MAX_BYTES + 1);

    assertThatThrownBy(() -> service(1, 0, Duration.ZERO).copy(CARLA, BOARD, copy -> {}))
        .isInstanceOf(BoardTooLargeToCopyException.class);

    verify(cards, never()).openCards(BOARD);
    verifyNoInteractions(boards);
  }

  @Test
  @DisplayName(
      "SC-MOB-034 — attente interrompue (arrêt du service) : refus, interruption conservée")
  void interrupted() throws Exception {
    BoardCopyService service = service(1, 1, Duration.ofMinutes(5));
    occupy(service);
    Future<Boolean> waiting =
        pool.submit(() -> {
          Thread.currentThread().interrupt();
          assertThatThrownBy(() -> service.copy(CARLA, BOARD, copy -> {}))
              .isInstanceOf(BoardCopyBusyException.class);
          return Thread.interrupted();
        });
    assertThat(waiting.get(10, TimeUnit.SECONDS)).isTrue();
  }
}
