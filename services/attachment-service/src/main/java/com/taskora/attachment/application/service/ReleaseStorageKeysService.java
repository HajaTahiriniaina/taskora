package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.ReleaseStorageKeysUseCase;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageReleaseReceiptPort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import java.util.List;

/** Libération (T4). Squelette sans comportement. */
public final class ReleaseStorageKeysService implements ReleaseStorageKeysUseCase {
  /**
   * Crée le service.
   *
   * @param receipts reçus
   * @param storage stockage
   * @param unitOfWork unité de travail (ouverte depuis {@code application.tx} seulement)
   */
  public ReleaseStorageKeysService(
      StorageReleaseReceiptPort receipts, ObjectStoragePort storage, UnitOfWorkPort unitOfWork) {}

  @Override
  public ReleaseResult release(String eventId, List<String> keys) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
