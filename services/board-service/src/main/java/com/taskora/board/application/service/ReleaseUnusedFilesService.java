package com.taskora.board.application.service;

import com.taskora.board.application.port.in.ReleaseUnusedFilesUseCase;
import com.taskora.board.application.port.in.UnusedFilesReport;
import com.taskora.board.application.port.in.UnusedFilesReport.Outcome;
import com.taskora.board.application.port.out.FileUsagePort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.StorageKeysReleased;
import com.taskora.board.domain.model.StorageKeys;
import com.taskora.board.domain.model.UploadKey;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

/**
 * Fichiers orphelins (SC-TRASH-024, SC-TRASH-025). Même règle d'usage et même chemin de suppression
 * que la purge ({@link FileUsagePort}, puis {@link StorageKeysReleased} par l'outbox).
 *
 * <p>Rien ne distingue un fichier orphelin de celui d'une autre installation qui partagerait le
 * même emplacement : au-delà de la moitié de fichiers inutilisés, la suppression exige que leur
 * nombre exact soit confirmé.
 */
public class ReleaseUnusedFilesService implements ReleaseUnusedFilesUseCase {
  private final FileUsagePort usages;
  private final OutboxPort outbox;
  private final UnitOfWorkPort unitOfWork;
  private final Clock clock;

  /**
   * Assemble le service.
   *
   * @param usages usages des fichiers dans toute la base
   * @param outbox outbox transactionnelle
   * @param unitOfWork transaction
   * @param clock horloge
   */
  public ReleaseUnusedFilesService(
      FileUsagePort usages, OutboxPort outbox, UnitOfWorkPort unitOfWork, Clock clock) {
    this.usages = usages;
    this.outbox = outbox;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  @Override
  public UnusedFilesReport count(List<String> keys) {
    return report(keys.size(), unused(keys).size(), Outcome.COUNTED, 0);
  }

  @Override
  public UnusedFilesReport release(List<String> keys, OptionalInt confirmed) {
    return unitOfWork.inTransaction(() -> releaseInTransaction(keys, confirmed));
  }

  private UnusedFilesReport releaseInTransaction(List<String> keys, OptionalInt confirmed) {
    List<String> unused = unused(keys);
    if (!unused.isEmpty()) {
      if (confirmed.isPresent() && confirmed.getAsInt() != unused.size()) {
        return report(keys.size(), unused.size(), Outcome.CONFIRMATION_MISMATCH, 0);
      }
      if (confirmed.isEmpty() && suspicious(keys.size(), unused.size())) {
        return report(keys.size(), unused.size(), Outcome.CONFIRMATION_REQUIRED, 0);
      }
    }
    Instant now = clock.instant();
    List<List<String>> blocks = StorageKeys.split(unused);
    for (List<String> block : blocks) {
      outbox.append(
          new StorageKeysReleased(UUID.randomUUID(), now, StorageKeysReleased.NO_BOARD, block));
    }
    return report(keys.size(), unused.size(), Outcome.RELEASED, blocks.size());
  }

  /** Clés qui ne servent nulle part ; une clé hors motif, invérifiable, compte comme utilisée. */
  private List<String> unused(List<String> keys) {
    Map<String, String> ids = new LinkedHashMap<>();
    for (String key : keys) {
      UploadKey.objectId(key).ifPresent(id -> ids.put(key, id));
    }
    if (ids.isEmpty()) {
      return List.of();
    }
    Set<String> used = usages.stillUsed(ids.values());
    List<String> unused = new ArrayList<>();
    ids.forEach((key, id) -> {
      if (!used.contains(id)) {
        unused.add(key);
      }
    });
    return unused;
  }

  private static boolean suspicious(int total, int unused) {
    return unused > total - unused;
  }

  private static UnusedFilesReport report(int total, int unused, Outcome outcome, int messages) {
    return new UnusedFilesReport(
        total, total - unused, unused, suspicious(total, unused), outcome, messages);
  }
}
