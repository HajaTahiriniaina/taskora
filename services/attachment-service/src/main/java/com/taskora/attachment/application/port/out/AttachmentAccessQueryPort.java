package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.AttachmentAccess;
import java.util.Optional;

/**
 * Requête d'accès d'une pièce jointe (A-ATT-6 point 2) : <b>une</b> lecture SQL, sans cache,
 * identique pour une pièce inexistante et pour un non-membre.
 */
public interface AttachmentAccessQueryPort {

  /**
   * Pièce jointe, état de sa carte, de sa liste et de ses tableaux, rôle du demandeur.
   *
   * @param userId demandeur
   * @param attachmentId pièce jointe
   * @return ligne d'accès, ou vide si la pièce n'existe pas
   */
  Optional<AttachmentAccess> findForAccess(long userId, int attachmentId);
}
