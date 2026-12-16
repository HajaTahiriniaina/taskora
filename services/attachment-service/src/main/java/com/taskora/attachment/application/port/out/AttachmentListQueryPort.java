package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.AttachmentRow;
import java.util.List;

/** Liste des pièces jointes d'une carte (A-ATT-19). Squelette de T2. */
public interface AttachmentListQueryPort {
  /**
   * Lit les pièces jointes, {@code created_at} puis {@code id} décroissants, sans cache.
   *
   * @param cardId carte
   * @return lignes
   */
  List<AttachmentRow> forCard(int cardId);
}
