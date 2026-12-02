package com.taskora.board.application.port.out;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.PositionShift;
import com.taskora.board.domain.model.UserId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Écritures sur {@code card} : numérotation, positions, archivage, corbeille (B-ADR-4 points 1 et
 * 2). Appelé dans la transaction du cas d'utilisation, après les verrous des listes ; les décalages
 * sont des {@code UPDATE} groupés.
 */
public interface CardCommandPort {

  /**
   * Carte verrouillée, lue sous verrou (état courant).
   *
   * @param id carte
   * @param list liste
   * @param board tableau
   * @param title titre
   * @param position position ({@code -1} si archivée ou dans la corbeille)
   * @param archived archivée
   * @param trashed dans la corbeille
   */
  record LockedCard(
      CardId id,
      ListId list,
      BoardId board,
      String title,
      int position,
      boolean archived,
      boolean trashed) {}

  /**
   * Carte à créer.
   *
   * @param title titre normalisé
   * @param position position (bas de la liste)
   * @param createdAt création
   * @param list liste
   * @param createdBy auteur
   * @param number numéro dans le tableau
   * @param board tableau
   */
  record NewCard(
      String title,
      int position,
      Instant createdAt,
      ListId list,
      UserId createdBy,
      int number,
      BoardId board) {}

  /**
   * Réserve le numéro suivant du tableau : {@code UPDATE board SET card_seq = LAST_INSERT_ID(…)}
   * puis {@code SELECT LAST_INSERT_ID()} sur la même connexion (verrou de la ligne {@code board}).
   * Doit être la <b>première</b> instruction de la transaction (B-ADR-14 point 16).
   *
   * @param board tableau
   * @return numéro réservé
   */
  int reserveNumber(BoardId board);

  /**
   * Confirme le numéro réservé après les verrous de la liste et des cartes : lecture cohérente de
   * {@code MAX(number)} (la <b>dernière</b> avant l'{@code INSERT}) ; si elle atteint le numéro
   * réservé ({@code card_seq} en retard), {@code card_seq} est repris au plus grand numéro + 1.
   *
   * @param board tableau
   * @param reserved numéro renvoyé par {@link #reserveNumber(BoardId)}
   * @return numéro à utiliser
   */
  int settleNumber(BoardId board, int reserved);

  /**
   * Nombre de cartes ouvertes d'une liste, par lecture verrouillante (état courant).
   *
   * @param list liste
   * @return nombre de cartes ni archivées ni dans la corbeille
   */
  int openCount(ListId list);

  /**
   * Crée une carte.
   *
   * @param card carte
   * @return identifiant
   */
  CardId insert(NewCard card);

  /**
   * Liste actuelle d'une carte (lecture sans verrou, avant l'ouverture de la transaction).
   *
   * @param card carte
   * @return liste, ou vide si la carte n'existe pas
   */
  Optional<ListId> listOf(CardId card);

  /**
   * Verrouille une carte ({@code FOR UPDATE}) et la relit.
   *
   * @param card carte
   * @return état courant, ou vide si elle n'existe plus
   */
  Optional<LockedCard> lock(CardId card);

  /**
   * Décale d'un seul {@code UPDATE} les cartes ouvertes d'une liste dont la position est dans la
   * plage, sauf une carte.
   *
   * @param list liste
   * @param shift décalage
   * @param except carte déplacée, jamais décalée
   */
  void shift(ListId list, PositionShift.Shift shift, CardId except);

  /**
   * Place une carte dans une liste à une position.
   *
   * @param card carte
   * @param list liste
   * @param position position
   */
  void place(CardId card, ListId list, int position);

  /**
   * Écrit la position d'une carte.
   *
   * @param card carte
   * @param position position
   */
  void setPosition(CardId card, int position);

  /**
   * Archive une carte (position {@code -1}).
   *
   * @param card carte
   * @param at instant
   */
  void archive(CardId card, Instant at);

  /**
   * Sort une carte des archives.
   *
   * @param card carte
   * @param position position (bas de sa liste)
   */
  void unarchive(CardId card, int position);

  /**
   * Met une carte dans la corbeille (position {@code -1}).
   *
   * @param card carte
   * @param by auteur
   * @param at instant
   */
  void trash(CardId card, UserId by, Instant at);

  /**
   * Sort une carte de la corbeille.
   *
   * @param card carte
   * @param position position (bas de sa liste), ou {@code null} si la carte reste aux archives
   *     (position inchangée)
   */
  void untrash(CardId card, @Nullable Integer position);

  /**
   * Assignés d'une carte.
   *
   * @param card carte
   * @return identifiants croissants
   */
  List<UserId> assignees(CardId card);
}
