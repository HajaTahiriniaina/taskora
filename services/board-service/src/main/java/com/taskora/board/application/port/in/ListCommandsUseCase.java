package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.UserId;

/**
 * Écritures sur les listes (board-service.yaml, T2 : {@code createList}, {@code reorderLists},
 * {@code updateList}, {@code trashList}, {@code archiveList}, {@code restoreArchivedList}, {@code
 * restoreTrashedList}). Chaque cas d'utilisation contrôle l'accès avant d'analyser le corps
 * (B-ADR-3 point 3) ; les corps sont reçus en octets.
 */
public interface ListCommandsUseCase {

  /**
   * Crée une liste en bout de tableau.
   *
   * @param caller appelant
   * @param board tableau
   * @param rawBody corps brut
   * @return la liste créée
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.ValidationException corps invalide
   */
  ListView create(UserId caller, BoardId board, byte[] rawBody);

  /**
   * Réordonne les listes ouvertes.
   *
   * @param caller appelant
   * @param board tableau
   * @param rawBody corps brut ({@code {"ids":[…]}})
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.ValidationException corps invalide
   */
  void reorder(UserId caller, BoardId board, byte[] rawBody);

  /**
   * Renomme une liste ou change sa couleur.
   *
   * @param caller appelant
   * @param list liste
   * @param rawBody corps brut
   * @return la liste modifiée
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   * @throws com.taskora.board.domain.exception.ValidationException corps invalide
   */
  ListView update(UserId caller, ListId list, byte[] rawBody);

  /**
   * Met une liste (et ses cartes) dans la corbeille.
   *
   * @param caller appelant
   * @param list liste
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     déjà dans la corbeille
   */
  void trash(UserId caller, ListId list);

  /**
   * Archive une liste (sans effet si elle l'est déjà).
   *
   * @param caller appelant
   * @param list liste
   * @return la liste
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   */
  ListView archive(UserId caller, ListId list);

  /**
   * Restaure une liste archivée en bout de tableau (sans effet si elle ne l'est pas).
   *
   * @param caller appelant
   * @param list liste
   * @return la liste
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   */
  ListView restoreArchived(UserId caller, ListId list);

  /**
   * Restaure une liste de la corbeille avec ses cartes.
   *
   * @param caller appelant
   * @param list liste
   * @return la liste
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException absente de la corbeille,
   *     inexistante ou appelant non membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException tableau dans la corbeille
   */
  ListView restoreTrashed(UserId caller, ListId list);
}
