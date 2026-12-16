package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.ListCardAttachmentsUseCase;
import com.taskora.attachment.application.port.out.AttachmentListQueryPort;
import com.taskora.attachment.application.port.out.CardManageQueryPort;
import com.taskora.attachment.domain.exception.ResourceNotFoundException;
import com.taskora.attachment.domain.model.AttachmentAccessPolicy;
import com.taskora.attachment.domain.model.AttachmentView;
import java.time.ZoneId;
import java.util.List;

/** Liste des pièces jointes d'une carte : accès, puis une requête de liste, sans cache. */
public final class ListCardAttachmentsService implements ListCardAttachmentsUseCase {
  private final CardManageQueryPort access;
  private final AttachmentListQueryPort list;
  private final ZoneId zone;

  /**
   * Crée le service.
   *
   * @param access requête d'accès
   * @param list requête de liste
   * @param zone fuseau historique
   */
  public ListCardAttachmentsService(
      CardManageQueryPort access, AttachmentListQueryPort list, ZoneId zone) {
    this.access = access;
    this.list = list;
    this.zone = zone;
  }

  @Override
  public List<AttachmentView> list(long userId, int cardId) {
    AttachmentAccessPolicy.check(
        access.findCardAccess(userId, cardId).orElseThrow(ResourceNotFoundException::new));
    return list.forCard(cardId).stream().map(row -> AttachmentView.of(row, zone)).toList();
  }
}
