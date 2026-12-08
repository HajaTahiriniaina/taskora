package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import com.taskora.board.domain.model.UserId;

/**
 * Checklist d'une carte (T3 : {@code addChecklistItem}, {@code updateChecklistItem}, {@code
 * deleteChecklistItem}). Tout membre, carte archivée comprise ; historique dans la même
 * transaction.
 */
public interface ChecklistCommandsUseCase {

  /**
   * Ajoute un élément en {@code max(position) + 1}.
   *
   * @param caller appelant
   * @param card carte
   * @param rawBody corps brut ({@code content})
   * @return élément créé
   */
  ChecklistItemView add(UserId caller, CardId card, byte[] rawBody);

  /**
   * Coche, décoche ou renomme un élément.
   *
   * @param caller appelant
   * @param item élément
   * @param rawBody corps brut ({@code done}, {@code content})
   * @return élément relu
   */
  ChecklistItemView update(UserId caller, ChecklistItemId item, byte[] rawBody);

  /**
   * Supprime un élément.
   *
   * @param caller appelant
   * @param item élément
   */
  void delete(UserId caller, ChecklistItemId item);
}
