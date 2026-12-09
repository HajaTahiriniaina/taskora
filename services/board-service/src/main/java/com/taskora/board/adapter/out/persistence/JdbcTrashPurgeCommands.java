package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.TrashPurgeCommandPort;
import com.taskora.board.domain.model.AttachmentFileKeys;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** Ordres JDBC de la purge, dans la transaction (squelette). */
public class JdbcTrashPurgeCommands implements TrashPurgeCommandPort {

  @Override
  public Optional<LockedItem> lock(
      PurgeTarget target, int id, PurgeMode mode, LocalDateTime bound) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public List<AttachmentFileKeys> readKeys(LockedItem item) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public Removed delete(LockedItem item) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
