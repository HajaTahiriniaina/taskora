package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.AbandonFilesUseCase;
import com.taskora.imports.application.port.out.BoardAbandonPort;
import com.taskora.imports.application.port.out.FileClaimPort;
import com.taskora.imports.application.port.out.MonotonicClockPort;
import com.taskora.imports.application.tx.FileOutcomeTransactions;
import com.taskora.imports.domain.file.LeftFile;
import com.taskora.imports.domain.file.QueuePosition;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * « Laisser sur Trello » (I-ADR-16) : une page est prise, envoyée à board-service, puis retirée de
 * la file. Une coupure laisse un lien en trop dans la file, jamais un lien perdu. Aucun appel
 * réseau dans une transaction.
 */
public class AbandonFilesService implements AbandonFilesUseCase {
  private static final int PAGE = 500;
  private static final System.Logger LOG = System.getLogger(AbandonFilesService.class.getName());

  private final FileClaimPort claims;
  private final FileOutcomeTransactions outcomes;
  private final BoardAbandonPort board;
  private final MonotonicClockPort clock;
  private final AbandonLimits limits;

  /**
   * Assemble le service.
   *
   * @param claims prises
   * @param outcomes écritures finales
   * @param board client de board-service
   * @param clock horloge monotone
   * @param limits échéance
   */
  public AbandonFilesService(
      FileClaimPort claims,
      FileOutcomeTransactions outcomes,
      BoardAbandonPort board,
      MonotonicClockPort clock,
      AbandonLimits limits) {
    this.claims = claims;
    this.outcomes = outcomes;
    this.board = board;
    this.clock = clock;
    this.limits = limits;
  }

  @Override
  public void abandon(long boardId) {
    long start = clock.nanoTime();
    String owner = UUID.randomUUID().toString();
    claims.deleteExpired();
    QueuePosition after = QueuePosition.START;
    int sent = 0;
    while (left(start).isPositive()) {
      List<QueuePosition> page = claims.nextFreePage(boardId, after, PAGE);
      if (page.isEmpty()) {
        return;
      }
      after = page.getLast();
      List<Long> ids = page.stream().map(QueuePosition::fileId).toList();
      try {
        List<LeftFile> files = claims.claimAll(boardId, ids, owner);
        Duration timeout = left(start);
        if (!files.isEmpty() && timeout.isPositive()) {
          if (!board.add(boardId, files, timeout)) {
            // Échéance atteinte après des pages écrites : état restant ; sinon board en échec.
            if (sent == 0) {
              throw new IllegalStateException("board-service n'a pas répondu à temps.");
            }
            return;
          }
          outcomes.abandoned(boardId, files.stream().map(LeftFile::id).toList(), owner);
          sent += files.size();
          LOG.log(
              System.Logger.Level.INFO,
              "Abandon : tableau " + boardId + ", " + files.size() + " fichiers laissés.");
        }
      } finally {
        claims.releaseAll(ids, owner);
      }
    }
  }

  private Duration left(long start) {
    return limits.deadline().minus(Duration.ofNanos(clock.nanoTime() - start));
  }
}
