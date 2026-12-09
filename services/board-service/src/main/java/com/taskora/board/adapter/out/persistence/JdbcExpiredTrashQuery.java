package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import java.time.LocalDateTime;
import java.util.List;

/** Sélection des éléments échus (squelette). */
public class JdbcExpiredTrashQuery implements ExpiredTrashQueryPort {

  @Override
  public List<Integer> expiredBoards(LocalDateTime bound, int afterId, int limit) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public List<Integer> expiredLists(LocalDateTime bound, int afterId, int limit) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public List<Integer> expiredCards(LocalDateTime bound, int afterId, int limit) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
