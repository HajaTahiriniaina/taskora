package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.UserId;

/**
 * Valeur d'un champ sur une carte (T3 : {@code setCustomValue}) : pose ou effacement, écriture
 * atomique, historique seulement si l'écriture est effective (E26).
 */
public interface SetCustomValueUseCase {

  /**
   * Pose ou efface la valeur.
   *
   * @param caller appelant
   * @param card carte
   * @param field champ
   * @param rawBody corps brut ({@code value})
   * @return fiche complète de la carte
   */
  CardDetailView set(UserId caller, CardId card, CustomFieldId field, byte[] rawBody);
}
