package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.AuthorizeTrelloFilesUseCase;
import com.taskora.imports.application.port.in.FileStatusQuery;
import com.taskora.imports.application.port.in.RetryFilesUseCase;
import com.taskora.imports.application.port.out.BoardAccessPort;
import com.taskora.imports.application.port.out.TrelloImportFilePort;
import com.taskora.imports.domain.file.QueueState;
import com.taskora.imports.domain.file.TrelloFilesRefusedException;
import java.util.Set;

/** Accès, état et remise en attente. */
public class TrelloFilesService
    implements AuthorizeTrelloFilesUseCase, FileStatusQuery, RetryFilesUseCase {
  private static final Set<String> MANAGERS = Set.of("owner", "admin");
  private static final int MAX_FAILURES = 100;

  private final BoardAccessPort access;
  private final TrelloImportFilePort files;

  /**
   * Assemble le service.
   *
   * @param access droits
   * @param files file
   */
  public TrelloFilesService(BoardAccessPort access, TrelloImportFilePort files) {
    this.access = access;
    this.files = files;
  }

  @Override
  public void authorize(long boardId, long userId) {
    String role = access.role(boardId, userId).orElseThrow(TrelloFilesRefusedException::notFound);
    if (!MANAGERS.contains(role)) {
      throw TrelloFilesRefusedException.notManager();
    }
  }

  @Override
  public QueueState state(long boardId) {
    return new QueueState(files.counts(boardId), files.failures(boardId, MAX_FAILURES));
  }

  @Override
  public void retry(long boardId) {
    files.retry(boardId, MAX_FAILURES);
  }
}
