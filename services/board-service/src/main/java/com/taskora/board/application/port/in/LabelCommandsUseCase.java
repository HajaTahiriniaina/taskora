package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.LabelId;
import com.taskora.board.domain.model.UserId;

/**
 * Étiquettes du tableau (T3 : {@code createLabel}, {@code updateLabel}, {@code deleteLabel}). Tout
 * membre ; politique d'accès avant l'analyse du corps ; aucune activité, aucune outbox.
 */
public interface LabelCommandsUseCase {

  /**
   * Crée une étiquette.
   *
   * @param caller appelant
   * @param board tableau
   * @param rawBody corps brut ({@code name}, {@code color})
   * @return étiquette créée
   */
  LabelView create(UserId caller, BoardId board, byte[] rawBody);

  /**
   * Renomme une étiquette ou change sa couleur.
   *
   * @param caller appelant
   * @param label étiquette
   * @param rawBody corps brut
   * @return étiquette relue
   */
  LabelView update(UserId caller, LabelId label, byte[] rawBody);

  /**
   * Supprime une étiquette (retirée de toutes les cartes).
   *
   * @param caller appelant
   * @param label étiquette
   */
  void delete(UserId caller, LabelId label);
}
