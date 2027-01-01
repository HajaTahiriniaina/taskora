package com.taskora.board.application.service;

import com.taskora.board.application.port.in.BoardCopyView;
import com.taskora.board.application.port.in.CopyBoardQuery;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.BoardCopyReadPort;
import com.taskora.board.application.port.out.BoardReadModelPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.BoardCopyBusyException;
import com.taskora.board.domain.exception.BoardTooLargeToCopyException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Copie d'un tableau (B-ADR-19). L'accès est contrôlé avant toute attente, puis de nouveau dans la
 * transaction de lecture. Une place, tenue de la lecture à la fin de l'envoi, borne la mémoire ;
 * l'attente ne tient aucune connexion à la base.
 */
public class BoardCopyService implements CopyBoardQuery {
  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessQueryPort access;
  private final BoardReadModelPort boards;
  private final BoardCopyReadPort cards;
  private final BoardCopyLimits limits;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /** Copies en mémoire ; équitable : premier arrivé, premier servi. */
  private final Semaphore places;

  /** Demandes admises : en cours ou en attente. */
  private final Semaphore admitted;

  /**
   * Assemble la copie.
   *
   * @param unitOfWork transaction de lecture (instantané cohérent)
   * @param access données d'accès
   * @param boards lecture de la coquille, celle de {@code GET /api/boards/{id}}
   * @param cards lecture des cartes ouvertes
   * @param limits bornes
   */
  public BoardCopyService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort access,
      BoardReadModelPort boards,
      BoardCopyReadPort cards,
      BoardCopyLimits limits) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.boards = boards;
    this.cards = cards;
    this.limits = limits;
    this.places = new Semaphore(limits.places(), true);
    this.admitted = new Semaphore(limits.places() + limits.waiting());
  }

  @Override
  public void copy(UserId caller, BoardId board, Consumer<BoardCopyView> delivery) {
    unitOfWork.inTransaction(() -> {
      policy.requireMember(access.load(board, caller));
      return true;
    });
    if (!admitted.tryAcquire()) {
      throw new BoardCopyBusyException();
    }
    try {
      takePlace();
      try {
        delivery.accept(unitOfWork.inTransaction(() -> read(caller, board)));
      } finally {
        places.release();
      }
    } finally {
      admitted.release();
    }
  }

  private BoardCopyView read(UserId caller, BoardId board) {
    policy.requireMember(access.load(board, caller));
    if (cards.weight(board) > limits.maxBytes()) {
      throw new BoardTooLargeToCopyException();
    }
    return new BoardCopyView(boards.board(board, caller), cards.openCards(board));
  }

  private void takePlace() {
    try {
      if (!places.tryAcquire(limits.maxWait().toNanos(), TimeUnit.NANOSECONDS)) {
        throw new BoardCopyBusyException();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new BoardCopyBusyException();
    }
  }
}
