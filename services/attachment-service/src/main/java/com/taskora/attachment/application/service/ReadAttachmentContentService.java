package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.AttachmentContent;
import com.taskora.attachment.application.port.in.ReadAttachmentContentUseCase;
import com.taskora.attachment.application.port.out.AttachmentAccessQueryPort;
import com.taskora.attachment.application.port.out.ObjectNotFoundException;
import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageContainerMissingException;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.AttachmentAccess;
import com.taskora.attachment.domain.model.AttachmentAccessPolicy;
import com.taskora.attachment.domain.model.KeyPattern;
import com.taskora.attachment.domain.model.StorageKey;

/**
 * Lecture des octets d'une pièce jointe : politique d'accès (une requête, aucun cache), puis objet.
 * Aucune lecture du stockage tant que l'accès n'est pas accordé (A-ATT-14 point 3).
 */
public final class ReadAttachmentContentService implements ReadAttachmentContentUseCase {
  private final AttachmentAccessQueryPort access;
  private final ObjectStoragePort storage;

  /**
   * Crée le service.
   *
   * @param access requête d'accès
   * @param storage stockage
   */
  public ReadAttachmentContentService(AttachmentAccessQueryPort access, ObjectStoragePort storage) {
    this.access = access;
    this.storage = storage;
  }

  @Override
  public AttachmentContent read(long userId, int attachmentId, boolean headOnly) {
    AttachmentAccess row =
        access.findForAccess(userId, attachmentId).orElseThrow(ResourceNotFoundException::new);
    AttachmentAccessPolicy.check(row);
    // Une clé hors motif (M3) ne peut jamais atteindre le stockage : introuvable.
    if (!KeyPattern.matches(row.storageKey())) {
      throw new ResourceNotFoundException();
    }
    StorageKey key = StorageKey.of(row.storageKey());
    try {
      if (headOnly) {
        storage.info(key).orElseThrow(ObjectNotFoundException::new);
        return new AttachmentContent(row.attachmentId(), row.size(), null);
      }
      return new AttachmentContent(row.attachmentId(), row.size(), storage.read(key));
    } catch (ObjectNotFoundException | StorageContainerMissingException e) {
      // DV-11 : objet absent du stockage → 404, et non 500 comme Symfony (D-ATT-7 = a). Contenant
      // absent : HEAD garde aussi son 404.
      throw new ResourceNotFoundException();
    }
  }
}
