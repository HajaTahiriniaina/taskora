package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.CardView;
import com.taskora.board.domain.model.CardId;
import java.util.List;
import java.util.Optional;

/**
 * Modèle de lecture des cartes (B-ADR-8) : hydratation <b>par lots</b>, nombre de requêtes constant
 * quel que soit le nombre de cartes, de commentaires, de pièces jointes, d'assignés. Aucune donnée
 * en cache (R9) : tout est relu à chaque appel.
 */
public interface CardReadModelPort {

  /**
   * Hydrate des cartes (champs du schéma {@code CardFields}) en 5 requêtes au plus, sans contrôle
   * d'accès : l'appelant a déjà filtré les identifiants (liste ou tableau accessible).
   *
   * @param ids identifiants de cartes
   * @return cartes dans l'ordre de {@code ids} ; un identifiant inconnu est omis ; liste vide sans
   *     requête si {@code ids} est vide
   */
  List<CardView> cards(List<CardId> ids);

  /**
   * Fiche d'une carte (champs de {@code CardDetail}) en 7 requêtes au plus, sans contrôle d'accès.
   *
   * @param card carte
   * @return fiche, ou vide si la carte n'existe plus
   */
  Optional<CardDetailView> detail(CardId card);
}
