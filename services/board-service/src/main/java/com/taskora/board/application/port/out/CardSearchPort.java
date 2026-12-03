package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardFilter;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import java.util.List;
import java.util.Map;

/**
 * Recherche des cartes ouvertes par liste et par filtre (B-ADR-8, B-ADR-14 point 5) : une requête
 * par appel, quel que soit le nombre de listes ou de cartes ; filtres traduits en SQL paramétré, la
 * comparaison de texte étant faite par la base. Sans contrôle d'accès : l'appelant a déjà vérifié
 * la liste ou le tableau.
 */
public interface CardSearchPort {

  /**
   * Identifiants des listes ouvertes (ni archivées ni dans la corbeille) d'un tableau.
   *
   * @param board tableau
   * @return identifiants
   */
  List<Integer> openListIds(BoardId board);

  /**
   * Une page de cartes ouvertes d'une liste, triées {@code position, id}.
   *
   * @param list liste
   * @param filter filtres
   * @param caller appelant (pour {@code mine})
   * @param offset décalage, ≥ 0
   * @param limit taille de page
   * @return identifiants dans l'ordre
   */
  List<CardId> pageIds(ListId list, CardFilter filter, UserId caller, long offset, int limit);

  /**
   * Nombre de cartes ouvertes correspondant aux filtres, par liste.
   *
   * @param lists listes
   * @param filter filtres
   * @param caller appelant
   * @return total par liste (0 pour une liste sans carte correspondante)
   */
  Map<ListId, Long> totals(List<ListId> lists, CardFilter filter, UserId caller);

  /**
   * Premières cartes de chaque liste (requête fenêtrée), triées {@code position, id}.
   *
   * @param lists listes
   * @param filter filtres
   * @param caller appelant
   * @param limit nombre de cartes par liste
   * @return identifiants dans l'ordre, par liste (absente si aucune carte)
   */
  Map<ListId, List<CardId>> firstPages(
      List<ListId> lists, CardFilter filter, UserId caller, int limit);
}
