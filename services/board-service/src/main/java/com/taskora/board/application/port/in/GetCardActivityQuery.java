package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;
import java.util.function.Supplier;

/** Historique d'une carte, du plus récent au plus ancien (SC-ACTIVITY-001 à 004, 007, 008). */
public interface GetCardActivityQuery {

  /**
   * Une page d'historique (pagination par curseur {@code (createdAt, id)}), après la politique
   * d'accès.
   *
   * @param caller appelant
   * @param card carte
   * @param request lecture des paramètres de requête, appelée APRÈS la politique d'accès : un
   *     non-membre ne reçoit jamais {@code Paramètre invalide.}
   * @return page
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException accès refusé
   * @throws com.taskora.board.domain.exception.ValidationException paramètre mal formé
   */
  ActivityPageView page(UserId caller, CardId card, Supplier<ActivityPageRequest> request);
}
