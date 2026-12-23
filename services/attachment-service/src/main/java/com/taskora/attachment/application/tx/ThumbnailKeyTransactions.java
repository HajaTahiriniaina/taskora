package com.taskora.attachment.application.tx;

import com.taskora.attachment.application.port.out.ThumbnailKeyWritePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;

/**
 * Transaction de la mise à jour conditionnelle de {@code thumb_key} (A-ATT-26 point 6, DV-28). Le
 * corps n'appelle que le port de persistance : ni stockage ni décodage.
 */
public final class ThumbnailKeyTransactions {
  private final UnitOfWorkPort unitOfWork;
  private final ThumbnailKeyWritePort thumbKeys;

  /**
   * Crée le point d'ouverture.
   *
   * @param unitOfWork unité de travail de la base
   * @param thumbKeys mise à jour conditionnelle
   */
  public ThumbnailKeyTransactions(UnitOfWorkPort unitOfWork, ThumbnailKeyWritePort thumbKeys) {
    this.unitOfWork = unitOfWork;
    this.thumbKeys = thumbKeys;
  }

  /**
   * Pose la clé si la ligne n'a pas encore de miniature, dans une transaction.
   *
   * @param attachmentId pièce jointe
   * @param thumbKey clé de la miniature écrite
   * @return vrai si cette clé a été retenue
   */
  public boolean claim(int attachmentId, String thumbKey) {
    return unitOfWork.inTransaction(() -> thumbKeys.updateThumbKeyIfAbsent(attachmentId, thumbKey))
        > 0;
  }
}
