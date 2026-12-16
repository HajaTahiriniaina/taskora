package com.taskora.attachment.application.port.in;

import java.io.Serial;

/** Aperçu PDF d'une pièce jointe, converti au premier appel (A-ATT-23). */
public interface GetAttachmentPreviewUseCase {
  /**
   * Clé de l'aperçu, en le produisant s'il n'existe pas encore.
   *
   * @param userId demandeur
   * @param attachmentId pièce jointe
   * @return valeur de {@code preview_key} retenue
   * @throws SlotUnavailableException aucune place de conversion dans le délai (DV-26)
   */
  String preview(long userId, int attachmentId);

  /** Aucune place de conversion libérée dans le délai : 503. */
  final class SlotUnavailableException extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;
  }
}
