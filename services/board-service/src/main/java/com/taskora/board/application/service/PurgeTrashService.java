package com.taskora.board.application.service;

import com.taskora.board.application.port.in.PurgeTrashUseCase;
import com.taskora.board.application.port.out.TrashAccessQueryPort;
import com.taskora.board.application.port.out.TrashAccessView;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.NotInTrashException;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ListId;
import com.taskora.board.domain.model.PurgeMode;
import com.taskora.board.domain.model.PurgeTarget;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.util.Optional;

/**
 * Routes {@code DELETE /api/trash/…} (B-ADR-17 point 2) : contrôle d'accès hors transaction, dans
 * l'ordre de l'ordre de travail T5 §1.3, puis purge en mode {@code USER}. Un refus n'écrit rien.
 */
public class PurgeTrashService implements PurgeTrashUseCase {
  private final TrashAccessQueryPort access;
  private final TrashPurger purger;
  private final TrashClockPort clock;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le service.
   *
   * @param access requêtes d'accès
   * @param purger cœur partagé
   * @param clock horloge de la purge
   */
  public PurgeTrashService(TrashAccessQueryPort access, TrashPurger purger, TrashClockPort clock) {
    this.access = access;
    this.purger = purger;
    this.clock = clock;
  }

  @Override
  public void purgeCard(UserId caller, CardId card) {
    policy.requireManagerOfTrashedChild(child(access.card(card, caller)));
    purgeChild(PurgeTarget.CARD, card.value(), caller);
  }

  @Override
  public void purgeList(UserId caller, ListId list) {
    policy.requireManagerOfTrashedChild(child(access.list(list, caller)));
    purgeChild(PurgeTarget.LIST, list.value(), caller);
  }

  @Override
  public void purgeBoard(UserId caller, BoardId board) {
    TrashAccessView view = access.board(board, caller);
    policy.requireOwnerOfTrashedBoard(view.present(), view.itselfInTrash(), view.role());
    Optional<TrashPurger.Purged> purged =
        purger.purge(
            PurgeTarget.BOARD,
            board.value(),
            PurgeMode.USER,
            PurgeTrigger.USER,
            caller,
            clock.purgeBound());
    if (purged.isEmpty()) {
      // Restauré ou déjà supprimé entre le contrôle et le verrou (SC-TRASH-013).
      throw new NotInTrashException();
    }
  }

  private void purgeChild(PurgeTarget target, int id, UserId caller) {
    Optional<TrashPurger.Purged> purged =
        purger.purge(target, id, PurgeMode.USER, PurgeTrigger.USER, caller, clock.purgeBound());
    if (purged.isEmpty()) {
      throw new ResourceNotFoundException(DomainMessages.ELEMENT_NOT_IN_TRASH);
    }
  }

  /** Vue d'accès de T5 → vue de la politique commune des enfants (la liste n'intervient pas). */
  private static ChildAccessView child(TrashAccessView view) {
    return new ChildAccessView(
        view.present(),
        view.board(),
        view.role(),
        view.itselfInTrash(),
        false,
        false,
        false,
        view.boardInTrash());
  }
}
