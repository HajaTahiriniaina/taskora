package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;

/**
 * Écritures qui placent une carte (board-service.yaml, T2 : {@code createCard}, {@code moveCard},
 * {@code trashCard}, {@code archiveCard}, {@code restoreArchivedCard}, {@code restoreTrashedCard}).
 * Le contrôle d'accès précède l'analyse du corps (B-ADR-3 point 3) ; les verrous suivent l'ordre
 * global de B-ADR-4.
 */
public interface CardPlacementUseCase {

  /**
   * Résultat d'un déplacement.
   *
   * @param id carte
   * @param listId liste d'arrivée
   * @param position position finale
   */
  record Moved(int id, int listId, int position) {}

  /**
   * Crée une carte en bas d'une liste.
   *
   * @param caller appelant
   * @param list liste
   * @param rawBody corps brut ({@code {"title":…}})
   * @return la carte créée
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException corps invalide
   */
  CardView create(UserId caller, ListId list, byte[] rawBody);

  /**
   * Déplace une carte dans sa liste ou vers une autre liste du même tableau.
   *
   * @param caller appelant
   * @param card carte
   * @param rawBody corps brut ({@code {"listId":…,"position":…}})
   * @return nouvelle place
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException carte ou liste
   *     inaccessible
   * @throws com.taskora.board.domain.exception.ValidationException carte archivée, liste archivée
   *     ou corps invalide
   */
  Moved move(UserId caller, CardId card, byte[] rawBody);

  /**
   * Met une carte dans la corbeille.
   *
   * @param caller appelant
   * @param card carte
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     déjà dans la corbeille
   */
  void trash(UserId caller, CardId card);

  /**
   * Archive une carte (sans effet si elle l'est déjà).
   *
   * @param caller appelant
   * @param card carte
   * @return fiche
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   */
  CardDetailView archive(UserId caller, CardId card);

  /**
   * Restaure une carte archivée en bas de sa liste (sans effet si elle ne l'est pas).
   *
   * @param caller appelant
   * @param card carte
   * @return fiche
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException liste archivée
   */
  CardDetailView restoreArchived(UserId caller, CardId card);

  /**
   * Restaure une carte de la corbeille.
   *
   * @param caller appelant
   * @param card carte
   * @return fiche
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException absente de la corbeille,
   *     inexistante ou appelant non membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException tableau dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException liste dans la corbeille
   */
  CardDetailView restoreTrashed(UserId caller, CardId card);
}
