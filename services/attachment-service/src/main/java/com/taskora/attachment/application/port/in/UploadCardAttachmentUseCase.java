package com.taskora.attachment.application.port.in;

import com.taskora.attachment.domain.model.AttachmentView;
import java.util.function.Supplier;

/** {@code POST /api/cards/{id}/attachments} (A-ATT-19). Squelette de T2. */
public interface UploadCardAttachmentUseCase {
  /**
   * Joint un fichier à une carte : accès, puis fichier (résolu paresseusement), objet, miniature,
   * transaction.
   *
   * @param userId appelant
   * @param cardId carte
   * @param file fournisseur du fichier, appelé après le contrôle d'accès seulement
   * @return pièce jointe créée
   */
  AttachmentView upload(long userId, int cardId, Supplier<UploadedFile> file);
}
