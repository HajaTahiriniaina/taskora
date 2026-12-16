package com.taskora.attachment.application.tx;

import com.taskora.attachment.application.port.out.AttachmentWritePort;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;

/**
 * Transaction de la mise à jour conditionnelle de {@code preview_key} (A-ATT-23 point 3, DV-25). Le
 * corps n'appelle que le port de persistance : ni stockage ni conversion.
 */
public final class PreviewKeyTransactions {
  private final UnitOfWorkPort unitOfWork;
  private final AttachmentWritePort attachments;

  /**
   * Crée le point d'ouverture.
   *
   * @param unitOfWork unité de travail de la base
   * @param attachments écritures des pièces jointes
   */
  public PreviewKeyTransactions(UnitOfWorkPort unitOfWork, AttachmentWritePort attachments) {
    this.unitOfWork = unitOfWork;
    this.attachments = attachments;
  }

  /**
   * Pose la clé si la ligne n'a pas encore d'aperçu, dans une transaction.
   *
   * @param attachmentId pièce jointe
   * @param previewKey clé de l'aperçu écrit
   * @return vrai si cette clé a été retenue
   */
  public boolean claim(int attachmentId, String previewKey) {
    return unitOfWork.inTransaction(
            () -> attachments.updatePreviewKeyIfAbsent(attachmentId, previewKey))
        > 0;
  }
}
