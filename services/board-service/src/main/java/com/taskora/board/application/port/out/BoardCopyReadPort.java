package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.domain.model.BoardId;
import java.util.List;

/**
 * Lecture de toutes les cartes ouvertes d'un tableau, sans contrôle d'accès : nombre de requêtes
 * constant quel que soit le nombre de cartes, aucune liste d'identifiants envoyée à la base.
 */
public interface BoardCopyReadPort {

  /**
   * Taille approchée de la copie, mesurée par la base sans rien charger (une requête).
   *
   * @param board tableau
   * @return octets des textes libres, plus un forfait par ligne
   */
  long weight(BoardId board);

  /**
   * Fiches des cartes ouvertes des listes ouvertes (7 requêtes), identiques à {@link
   * CardReadModelPort#detail}.
   *
   * @param board tableau
   * @return fiches dans l'ordre des listes puis des positions ({@code id} à égalité)
   */
  List<CardDetailView> openCards(BoardId board);
}
