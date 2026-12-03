package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.UserId;

/** Fiche d'une carte ouverte ou archivée (SC-CARD-004, SC-ARCHIVE-007). */
public interface GetCardQuery {

  /**
   * Fiche complète, après la politique d'accès aux ressources enfants.
   *
   * @param caller appelant
   * @param card carte
   * @return fiche
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre
   *     ({@code Ressource introuvable.}) ou dans la corbeille ({@code Cet élément est dans la
   *     corbeille.})
   */
  CardDetailView getCard(UserId caller, CardId card);
}
