package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;

/**
 * Assignation d'une carte à un membre, ou retrait (SC-CARD-009 ; opération {@code toggleAssignee}).
 */
public interface ToggleAssigneeUseCase {

  /**
   * Bascule l'assignation de {@code userId} (corps) : assigné → désassigné, sinon assigné et
   * notifié ({@code card_assigned}, jamais l'acteur). L'adhésion de l'assigné est lue {@code LOCK
   * IN SHARE MODE} (B-ADR-4 point 3) : un retrait concurrent du membre ne laisse jamais un assigné
   * non membre.
   *
   * @param caller appelant
   * @param card carte
   * @param rawBody octets du corps
   * @return fiche de la carte après la bascule
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException accès refusé
   * @throws com.taskora.board.domain.exception.ValidationException utilisateur inexistant ou non
   *     membre du tableau (E28) ; corps invalide
   */
  CardDetailView toggle(UserId caller, CardId card, byte[] rawBody);
}
