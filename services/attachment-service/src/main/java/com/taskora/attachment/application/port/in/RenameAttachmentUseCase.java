package com.taskora.attachment.application.port.in;

import com.taskora.attachment.domain.model.AttachmentView;
import java.util.function.Supplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/** {@code PATCH /api/attachments/{id}} (A-ATT-19). Squelette de T2. */
public interface RenameAttachmentUseCase {
  /**
   * Renomme une pièce jointe : accès, garde E3, puis corps.
   *
   * @param userId appelant
   * @param attachmentId pièce jointe
   * @param rawName fournisseur de la valeur brute de {@code name}, appelé après la garde
   * @return pièce jointe renommée
   */
  AttachmentView rename(long userId, int attachmentId, Supplier<@Nullable Object> rawName);
}
