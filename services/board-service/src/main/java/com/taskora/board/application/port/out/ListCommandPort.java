package com.taskora.board.application.port.out;

import com.taskora.board.application.port.in.ListView;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Écritures sur {@code board_list} et verrous associés (B-ADR-4 point 2). Toutes les méthodes sont
 * appelées dans la transaction du cas d'utilisation, dans l'ordre global {@code board} → {@code
 * board_list} ; un {@code UPDATE} ne touche que les colonnes modifiées.
 */
public interface ListCommandPort {

  /**
   * Liste verrouillée, lue sous verrou (état courant, jamais celui d'un instantané).
   *
   * @param id liste
   * @param board tableau
   * @param title titre
   * @param position position
   * @param trashed dans la corbeille
   * @param archived archivée
   */
  record LockedList(
      ListId id, BoardId board, String title, int position, boolean trashed, boolean archived) {

    /**
     * Liste ouverte : ni archivée ni dans la corbeille.
     *
     * @return vrai si la liste est affichée sur le tableau
     */
    public boolean open() {
      return !trashed && !archived;
    }
  }

  /**
   * Verrouille la ligne du tableau ({@code SELECT … FOR UPDATE}) : sérialise les créations,
   * réordonnancements et restaurations de listes, et les créations de cartes du tableau.
   *
   * @param board tableau
   */
  void lockBoard(BoardId board);

  /**
   * Verrouille des listes ({@code FOR UPDATE}) par identifiants croissants et les relit.
   *
   * @param lists listes, <b>déjà triées</b> par identifiant croissant et sans doublon
   * @return les listes qui existent, par identifiant croissant
   */
  List<LockedList> lock(List<ListId> lists);

  /**
   * Verrouille <b>toutes</b> les listes d'un tableau (ouvertes, archivées, dans la corbeille) par
   * identifiants croissants et les relit : positions maximales et ordre sont calculés sur l'état
   * courant, sans lecture cohérente (un instantané peut ignorer la validation d'une transaction qui
   * vient de libérer le verrou, B-ADR-4 point 4).
   *
   * @param board tableau
   * @return ses listes, par identifiant croissant
   */
  List<LockedList> lockAll(BoardId board);

  /**
   * Crée une liste.
   *
   * @param board tableau
   * @param title titre normalisé
   * @param position position
   * @return identifiant de la liste
   */
  ListId insert(BoardId board, String title, int position);

  /**
   * Écrit la position d'une liste.
   *
   * @param list liste
   * @param position position
   */
  void setPosition(ListId list, int position);

  /**
   * Modifie le titre et/ou la couleur.
   *
   * @param list liste
   * @param title nouveau titre, ou {@code null} pour ne pas le modifier
   * @param colorChanged la couleur est à écrire
   * @param color nouvelle couleur (ou {@code null} pour l'effacer) si {@code colorChanged}
   */
  void update(ListId list, @Nullable String title, boolean colorChanged, @Nullable String color);

  /**
   * Met la liste dans la corbeille (la liste seule).
   *
   * @param list liste
   * @param by auteur
   * @param at instant
   */
  void markTrashed(ListId list, UserId by, Instant at);

  /**
   * Archive la liste.
   *
   * @param list liste
   * @param at instant
   */
  void markArchived(ListId list, Instant at);

  /**
   * Sort la liste des archives et la place en bout de tableau.
   *
   * @param list liste
   * @param position position
   */
  void restoreArchived(ListId list, int position);

  /**
   * Sort la liste de la corbeille.
   *
   * @param list liste
   * @param position nouvelle position, ou {@code null} si la liste reste aux archives
   */
  void restoreTrashed(ListId list, @Nullable Integer position);

  /**
   * Liste exposée avec le nombre de ses cartes ouvertes.
   *
   * @param list liste
   * @return la liste, ou vide si elle n'existe plus
   */
  Optional<ListView> view(ListId list);
}
