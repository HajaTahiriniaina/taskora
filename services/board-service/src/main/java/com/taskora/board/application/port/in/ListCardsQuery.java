package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import java.util.function.Supplier;

/** Page de cartes ouvertes d'une liste, filtrée (SC-LIST-005, SC-CARD-023 à 025). */
public interface ListCardsQuery {

  /**
   * Page de cartes, après la politique d'accès aux ressources enfants.
   *
   * @param caller appelant
   * @param list liste (ouverte ou archivée)
   * @param request analyse des paramètres, appelée <b>après</b> la politique d'accès
   * @return page
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException {@code Paramètre invalide.}
   */
  CardPageView listCards(UserId caller, ListId list, Supplier<CardPageRequest> request);
}
