package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.ChildAccessView;

/**
 * Chargement des données d'accès à une ressource enfant par <b>une seule</b> requête (B-ADR-3
 * points 1 et 7) : le même nombre de requêtes pour une ressource inexistante et pour celle d'un
 * tableau dont l'appelant n'est pas membre.
 */
public interface ChildAccessQueryPort {

  /**
   * Accès d'un appelant à une carte.
   *
   * @param card carte
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si la carte n'existe pas)
   */
  ChildAccessView card(CardId card, UserId caller);

  /**
   * Accès d'un appelant à une liste.
   *
   * @param list liste
   * @param caller appelant
   * @return vue d'accès ({@link ChildAccessView#missing()} si la liste n'existe pas)
   */
  ChildAccessView list(ListId list, UserId caller);
}
