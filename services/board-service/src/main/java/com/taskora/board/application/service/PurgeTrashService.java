package com.taskora.board.application.service;

import com.taskora.board.application.port.in.PurgeTrashUseCase;
import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;

/** Routes {@code DELETE /api/trash/…} (B-ADR-17 point 2). */
public class PurgeTrashService implements PurgeTrashUseCase {
  private final TrashAccessQueryPort access;
  private final TrashPurger purger;
  private final TrashClockPort clock;

  /**
   * Assemble le service.
   *
   * @param access requêtes d'accès
   * @param purger cœur partagé
   * @param clock horloge de la purge
   */
  public PurgeTrashService(TrashAccessQueryPort access, TrashPurger purger, TrashClockPort clock) {
    this.access = access;
    this.purger = purger;
    this.clock = clock;
  }

  @Override
  public void purgeCard(UserId caller, CardId card) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void purgeList(UserId caller, ListId list) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public void purgeBoard(UserId caller, BoardId board) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
