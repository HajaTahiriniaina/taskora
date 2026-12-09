package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashAccessView;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;

/** Requêtes d'accès de la suppression définitive (squelette). */
public class JdbcTrashAccessQuery implements TrashAccessQueryPort {

  @Override
  public TrashAccessView card(CardId id, UserId caller) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public TrashAccessView list(ListId id, UserId caller) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public TrashAccessView board(BoardId id, UserId caller) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
