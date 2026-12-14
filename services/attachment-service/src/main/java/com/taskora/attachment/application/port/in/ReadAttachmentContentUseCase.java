package com.taskora.attachment.application.port.in;

/** Lecture des octets d'une pièce jointe, {@code GET|HEAD /api/attachments/{id}/content}. */
public interface ReadAttachmentContentUseCase {

  /**
   * Contrôle l'accès (A-ATT-6) puis ouvre l'objet. Aucune lecture du stockage avant l'accès.
   *
   * @param userId demandeur
   * @param attachmentId pièce jointe
   * @param headOnly vrai pour {@code HEAD} : existence de l'objet, sans le télécharger
   * @return contenu à diffuser (à fermer)
   * @throws com.taskora.attachment.domain.exception.ResourceNotFoundException inexistante,
   *     non-membre, ou objet absent du stockage
   * @throws com.taskora.attachment.domain.exception.InTrashException dans la corbeille
   */
  AttachmentContent read(long userId, int attachmentId, boolean headOnly);
}
