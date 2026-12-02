package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.BoardTrashView;
import com.taskora.board.application.port.in.ListView;
import com.taskora.board.domain.model.ArchiveSearch;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import java.util.List;

/**
 * Lectures des archives et de la corbeille d'un tableau (B-ADR-8) : nombre de requêtes constant,
 * sans contrôle d'accès (l'appelant a déjà vérifié le tableau).
 */
public interface ArchiveTrashReadPort {

  /**
   * Carte archivée trouvée : identifiant et titre de sa liste.
   *
   * @param card carte
   * @param listTitle titre de la liste
   */
  record ArchivedRef(CardId card, String listTitle) {}

  /**
   * Page de cartes archivées.
   *
   * @param total cartes archivées correspondant à la recherche
   * @param refs cartes de la page, de la plus récemment archivée à la plus ancienne
   */
  record ArchivedPage(long total, List<ArchivedRef> refs) {}

  /**
   * Cartes archivées, hors corbeille, dont la liste n'est pas dans la corbeille ; tri {@code
   * archived_at} décroissant puis {@code id} décroissant.
   *
   * @param board tableau
   * @param search recherche
   * @param offset décalage, ≥ 0
   * @param limit taille de page
   * @return total et page
   */
  ArchivedPage archivedCards(BoardId board, ArchiveSearch search, long offset, int limit);

  /**
   * Listes archivées hors corbeille ({@code archived_at} décroissant puis {@code position, id}).
   *
   * @param board tableau
   * @return listes avec leur nombre de cartes ouvertes
   */
  List<ListView> archivedLists(BoardId board);

  /**
   * Listes et cartes à la corbeille ({@code deleted_at} décroissant puis {@code id} croissant).
   *
   * @param board tableau
   * @param cardLimit nombre maximal de cartes
   * @return corbeille
   */
  BoardTrashView trash(BoardId board, int cardLimit);
}
