package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.PreviewCandidate;
import java.util.Optional;

/**
 * Lecture de l'aperçu d'une pièce jointe : la requête d'accès d'A-ATT-6 étendue au nom et à {@code
 * preview_key}, en <b>une</b> lecture SQL, sans cache.
 */
public interface AttachmentPreviewQueryPort {
  /**
   * Pièce jointe, état d'accès, nom et clé d'aperçu.
   *
   * @param userId demandeur
   * @param attachmentId pièce jointe
   * @return ligne, ou vide si la pièce n'existe pas
   */
  Optional<PreviewCandidate> findForPreview(long userId, int attachmentId);
}
