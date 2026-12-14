package com.taskora.board.domain.policy;

import com.taskora.board.domain.exception.BoardInTrashException;
import com.taskora.board.domain.exception.BoardNotFoundException;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ForbiddenException;
import com.taskora.board.domain.exception.NotInTrashException;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.Role;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Politique d'accès (B-ADR-3, spec §5.3), Java pur. Un non-membre est traité exactement comme un
 * tableau inexistant ; le contrôle précède toute analyse du corps.
 */
public final class BoardAccessPolicy {

  /** Crée la politique (sans état). */
  public BoardAccessPolicy() {
    // sans état
  }

  /**
   * Accès d'un membre à un tableau ouvert.
   *
   * @param view données d'accès
   * @return rôle de l'appelant
   * @throws com.taskora.board.domain.exception.BoardNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException membre, tableau dans la
   *     corbeille
   */
  public Role requireMember(BoardAccessView view) {
    Role role = view.callerRole();
    if (!view.exists() || role == null) {
      throw new BoardNotFoundException();
    }
    if (view.deletedAt() != null) {
      throw new BoardInTrashException();
    }
    return role;
  }

  /**
   * Accès d'un gestionnaire ({@code owner} ou {@code admin}).
   *
   * @param view données d'accès
   * @return rôle de l'appelant
   * @throws com.taskora.board.domain.exception.ForbiddenException {@code Action réservée aux
   *     administrateurs du tableau.}
   */
  public Role requireManager(BoardAccessView view) {
    Role role = requireMember(view);
    if (!role.canManage()) {
      throw new ForbiddenException(DomainMessages.MANAGER_ONLY);
    }
    return role;
  }

  /**
   * Action réservée au propriétaire d'un tableau ouvert (mise à la corbeille).
   *
   * @param view données d'accès
   * @param forbiddenMessage message du 403 pour un autre membre
   * @throws com.taskora.board.domain.exception.ForbiddenException membre non propriétaire
   */
  public void requireOwner(BoardAccessView view, String forbiddenMessage) {
    if (requireMember(view) != Role.OWNER) {
      throw new ForbiddenException(forbiddenMessage);
    }
  }

  /**
   * Accès d'un membre à une ressource enfant (liste ou carte), B-ADR-3 points 2 et 7. Ordre
   * identique à {@code ApiController::findForMember} de Symfony : inexistante ou tableau d'un
   * non-membre → {@code Ressource introuvable.} (même chemin, mêmes en-têtes), puis, pour un
   * membre, ressource dans la corbeille (elle-même, sa liste ou son tableau) → {@code Cet élément
   * est dans la corbeille.}
   *
   * @param view données d'accès
   * @return rôle de l'appelant
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistante, non-membre ou
   *     dans la corbeille
   */
  public Role requireMemberOfChild(ChildAccessView view) {
    Role role = view.callerRole();
    if (!view.exists() || role == null) {
      throw new ResourceNotFoundException();
    }
    if (view.inTrash()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_IN_TRASH);
    }
    return role;
  }

  /**
   * Accès d'un membre à un enfant rattaché <b>directement</b> au tableau (étiquette, champ
   * personnalisé, T3) : {@code ApiController::findForMember} de Symfony, où {@code
   * Trash::isTrashed} ne voit pas ces enfants. Inexistant ou tableau d'un non-membre → {@code
   * Ressource introuvable.} (même chemin) ; membre et tableau dans la corbeille → {@code Ce tableau
   * est dans la corbeille.}
   *
   * @param view données d'accès
   * @return rôle de l'appelant
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.BoardInTrashException membre, tableau dans la
   *     corbeille
   */
  public Role requireMemberOfBoardChild(ChildAccessView view) {
    Role role = view.callerRole();
    if (!view.exists() || role == null) {
      throw new ResourceNotFoundException();
    }
    if (view.boardTrashed()) {
      throw new BoardInTrashException();
    }
    return role;
  }

  /**
   * Restauration d'une carte ou d'une liste de la corbeille.
   *
   * <p>Routes {@code /api/trash/cards/{id}/restore} et {@code /api/trash/lists/{id}/restore} :
   * inexistante, pas elle-même dans la corbeille ou appelant non membre →{@code Cet élément n’est
   * pas dans la corbeille.} (même chemin) ; membre et tableau dans la corbeille → {@code Ce tableau
   * est dans la corbeille.}
   *
   * @param view données d'accès
   * @return rôle de l'appelant (le droit de gestion éventuel est contrôlé par l'appelant)
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException {@code Cet élément n’est
   *     pas dans la corbeille.}
   * @throws com.taskora.board.domain.exception.BoardInTrashException membre, tableau dans la
   *     corbeille
   */
  public Role requireTrashedChild(ChildAccessView view) {
    Role role = view.callerRole();
    if (!view.exists() || role == null || !view.trashed()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_NOT_IN_TRASH);
    }
    if (view.boardTrashed()) {
      throw new BoardInTrashException();
    }
    return role;
  }

  /**
   * Restauration ({@code /api/trash/boards/{id}/restore}) : propriétaire d'un tableau dans la
   * corbeille.
   *
   * @param view données d'accès
   * @throws com.taskora.board.domain.exception.NotInTrashException absent de la corbeille,
   *     inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.ForbiddenException {@code Seul le propriétaire du
   *     tableau peut le restaurer ou le supprimer.}
   */
  public void requireOwnerOfTrashedBoard(BoardAccessView view) {
    requireOwnerOfTrashedBoard(view.exists(), view.deletedAt() != null, view.callerRole());
  }

  /**
   * Restauration ou suppression définitive d'un tableau : propriétaire d'un tableau dans la
   * corbeille (même texte de refus, T5 : {@code DELETE /api/trash/boards/{id}}).
   *
   * @param exists le tableau existe
   * @param inTrash le tableau est lui-même dans la corbeille
   * @param callerRole rôle de l'appelant, ou {@code null} s'il n'est pas membre
   * @throws com.taskora.board.domain.exception.NotInTrashException absent de la corbeille,
   *     inexistant ou non-membre
   * @throws com.taskora.board.domain.exception.ForbiddenException {@code Seul le propriétaire du
   *     tableau peut le restaurer ou le supprimer.}
   */
  public void requireOwnerOfTrashedBoard(
      boolean exists, boolean inTrash, @Nullable Role callerRole) {
    if (!exists || callerRole == null || !inTrash) {
      throw new NotInTrashException();
    }
    if (callerRole != Role.OWNER) {
      throw new ForbiddenException(DomainMessages.OWNER_ONLY_RESTORE);
    }
  }

  /**
   * Suppression définitive d'une carte ou d'une liste de la corbeille (T5, ordre de §1.3 de l'ordre
   * de travail) : inexistante, pas elle-même dans la corbeille ou appelant non membre → {@code Cet
   * élément n’est pas dans la corbeille.} ; tableau dans la corbeille → {@code Ce tableau est dans
   * la corbeille.} ; simple membre → 403.
   *
   * @param view données d'accès
   * @throws com.taskora.board.domain.exception.ResourceNotFoundException {@code Cet élément n’est
   *     pas dans la corbeille.}
   * @throws com.taskora.board.domain.exception.BoardInTrashException membre, tableau dans la
   *     corbeille
   * @throws com.taskora.board.domain.exception.ForbiddenException simple membre
   */
  public void requireManagerOfTrashedChild(ChildAccessView view) {
    if (!requireTrashedChild(view).canManage()) {
      throw new ForbiddenException(DomainMessages.ADMIN_ONLY_PURGE);
    }
  }
}
