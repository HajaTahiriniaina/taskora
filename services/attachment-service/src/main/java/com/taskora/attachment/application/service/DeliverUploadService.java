package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.DeliverUploadUseCase;
import com.taskora.attachment.application.port.in.UploadDelivery;
import com.taskora.attachment.application.port.out.DownloadNameQueryPort;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.domain.model.StorageKey;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Diffusion d'un fichier public (A-ATT-13 point 4). Squelette de T1 : BackCodeur implémente. */
public final class DeliverUploadService implements DeliverUploadUseCase {
  /**
   * Crée le service.
   *
   * @param names requête du nom de téléchargement
   * @param storage stockage
   */
  public DeliverUploadService(DownloadNameQueryPort names, ObjectStoragePort storage) {
    // Squelette : les dépendances sont conservées par l'implémentation de T1.
  }

  @Override
  public UploadDelivery deliver(StorageKey key, @Nullable String rawQuery) {
    throw new UnsupportedOperationException("T1 : DeliverUploadService.deliver");
  }
}
