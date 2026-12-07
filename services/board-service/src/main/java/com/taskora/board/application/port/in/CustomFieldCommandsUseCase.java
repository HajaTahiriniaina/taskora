package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.UserId;

/**
 * Champs personnalisés du tableau (T3 : {@code createCustomField}, {@code updateCustomField},
 * {@code deleteCustomField}). Tout membre ; aucune activité, aucune outbox.
 */
public interface CustomFieldCommandsUseCase {

  /**
   * Crée un champ en {@code max(position) + 1}.
   *
   * @param caller appelant
   * @param board tableau
   * @param rawBody corps brut ({@code name}, {@code type}, {@code options}, {@code showOnCard})
   * @return champ créé
   */
  CustomFieldView create(UserId caller, BoardId board, byte[] rawBody);

  /**
   * Renomme un champ, remplace ses options ou change son affichage ({@code type} ignoré).
   *
   * @param caller appelant
   * @param field champ
   * @param rawBody corps brut
   * @return champ relu
   */
  CustomFieldView update(UserId caller, CustomFieldId field, byte[] rawBody);

  /**
   * Supprime un champ et ses valeurs.
   *
   * @param caller appelant
   * @param field champ
   */
  void delete(UserId caller, CustomFieldId field);
}
