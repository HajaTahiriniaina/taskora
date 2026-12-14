package com.taskora.attachment.domain.model;

import com.taskora.attachment.domain.exception.InTrashException;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;

/**
 * Politique d'accès en lecture à une pièce jointe, dans l'ordre d'{@code ApiController::
 * findForMember} (A-ATT-6 point 3) : un non-membre ne distingue pas une pièce inexistante d'une
 * pièce interdite ; la corbeille n'est révélée qu'à un membre ; une carte archivée reste
 * accessible.
 */
public final class AttachmentAccessPolicy {
  private AttachmentAccessPolicy() {}

  /**
   * Contrôle l'accès.
   *
   * @param access ligne d'accès
   * @throws ResourceNotFoundException le demandeur n'est pas membre du tableau
   * @throws InTrashException la carte, la liste ou un tableau est dans la corbeille
   */
  public static void check(AttachmentAccess access) {
    if (access.role() == null) {
      throw new ResourceNotFoundException();
    }
    if (access.cardTrashed() || access.listTrashed() || access.listBoardTrashed()) {
      throw new InTrashException(InTrashException.ITEM);
    }
    if (access.cardBoardTrashed()) {
      throw new InTrashException(InTrashException.BOARD);
    }
  }
}
