package com.taskora.attachment.application.port.in;

import java.util.Optional;

/** Miniature à la demande (T4, A-ATT-26, SC-ATTACH-064 et 065). Squelette. */
public interface EnsureThumbnailUseCase {
  /**
   * Garantit la miniature d'une pièce jointe image.
   *
   * @param attachmentId pièce jointe
   * @return clé rendue au client, ou vide ({@code thumbKey: null})
   * @throws com.taskora.attachment.domain.exception.ResourceNotFoundException ligne inexistante
   */
  Optional<String> ensure(int attachmentId);
}
