package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.EnsureThumbnailUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.ThumbnailCandidateQueryPort;
import com.taskora.attachment.application.port.out.ThumbnailKeyWritePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import java.time.Duration;
import java.util.Optional;

/** Miniature à la demande (T4). Squelette sans comportement. */
public final class EnsureThumbnailService implements EnsureThumbnailUseCase {
  /**
   * Crée le service.
   *
   * @param candidates lecture de la ligne
   * @param thumbKeys mise à jour conditionnelle
   * @param storage stockage
   * @param ingestion miniature de T2
   * @param unitOfWork unité de travail (ouverte depuis {@code application.tx} seulement)
   * @param concurrency places (2)
   * @param wait attente d'une place (3 s)
   */
  public EnsureThumbnailService(
      ThumbnailCandidateQueryPort candidates,
      ThumbnailKeyWritePort thumbKeys,
      ObjectStoragePort storage,
      FileIngestion ingestion,
      UnitOfWorkPort unitOfWork,
      int concurrency,
      Duration wait) {}

  @Override
  public Optional<String> ensure(int attachmentId) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
