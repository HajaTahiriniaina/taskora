package com.taskora.attachment.application.port.in;

import com.taskora.attachment.domain.model.AttachmentView;
import java.util.List;

/** {@code GET /api/cards/{id}/attachments} (A-ATT-19). Squelette de T2. */
public interface ListCardAttachmentsUseCase {
  /**
   * Liste les pièces jointes d'une carte, plus récentes d'abord.
   *
   * @param userId appelant
   * @param cardId carte
   * @return représentations
   */
  List<AttachmentView> list(long userId, int cardId);
}
