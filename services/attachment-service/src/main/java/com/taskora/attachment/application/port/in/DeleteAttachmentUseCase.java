package com.taskora.attachment.application.port.in;

/** {@code DELETE /api/attachments/{id}} (A-ATT-19). Squelette de T2. */
public interface DeleteAttachmentUseCase {
  /**
   * Supprime une pièce jointe : accès, garde E3, transaction, puis objets.
   *
   * @param userId appelant
   * @param attachmentId pièce jointe
   */
  void delete(long userId, int attachmentId);
}
