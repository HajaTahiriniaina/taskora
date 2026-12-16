package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.AttachmentAccess;
import com.taskora.attachment.domain.model.ManagedAttachment;
import java.util.Optional;

/**
 * Requêtes d'accès des opérations de T2 (A-ATT-6, A-ATT-19) : <b>une</b> lecture par appel, sans
 * cache, identique pour une ressource inexistante et pour un non-membre.
 */
public interface CardManageQueryPort {
  /**
   * Accès à une carte.
   *
   * @param userId demandeur
   * @param cardId carte
   * @return corbeille et rôle du demandeur, ou vide si la carte n'existe pas
   */
  Optional<AttachmentAccess> findCardAccess(long userId, int cardId);

  /**
   * Accès à une pièce jointe, avec sa ligne.
   *
   * @param userId demandeur
   * @param attachmentId pièce jointe
   * @return pièce jointe et accès, ou vide si elle n'existe pas
   */
  Optional<ManagedAttachment> findAttachment(long userId, int attachmentId);
}
