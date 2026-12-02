package com.taskora.board.application.service;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.ToggleAssigneeUseCase;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.CardEditorPort;
import com.taskora.board.application.port.out.CardEditorPort.CardState;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UserDirectoryPort;
import com.taskora.board.domain.event.NotificationRequested;
import com.taskora.board.domain.event.NotificationTexts;
import com.taskora.board.domain.event.NotificationType;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.PhpValues;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.model.UserSummary;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Assignation d'une carte ({@code CardController::toggleAssignee} de Symfony, corrigé par E28).
 * Ordre : politique d'accès → corps → adhésion de l'assigné lue {@code LOCK IN SHARE MODE} (B-ADR-4
 * point 3 : le retrait d'un membre la verrouille en exclusif et supprime ses assignations dans sa
 * transaction) → carte verrouillée → bascule, historique et notification dans la même transaction.
 * L'acteur n'est jamais notifié.
 */
public class ToggleAssigneeService implements ToggleAssigneeUseCase {
  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final CardEditorPort cards;
  private final ActivityWriterPort activities;
  private final OutboxPort outbox;
  private final UserDirectoryPort users;
  private final CardReadModelPort reads;
  private final RequestBodyParser parser;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param access données d'accès aux ressources enfants
   * @param cards écritures de cartes
   * @param activities historique
   * @param outbox outbox transactionnelle
   * @param users lecture de {@code taskora.user}
   * @param reads fiche renvoyée
   * @param parser analyse du corps
   */
  public ToggleAssigneeService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      CardEditorPort cards,
      ActivityWriterPort activities,
      OutboxPort outbox,
      UserDirectoryPort users,
      CardReadModelPort reads,
      RequestBodyParser parser) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.cards = cards;
    this.activities = activities;
    this.outbox = outbox;
    this.users = users;
    this.reads = reads;
    this.parser = parser;
  }

  @Override
  public CardDetailView toggle(UserId caller, CardId card, byte[] rawBody) {
    return unitOfWork.inTransaction(() -> {
      ChildAccessView view = access.card(card, caller);
      policy.requireMemberOfChild(view);
      ParsedBody body = parser.parse(rawBody);
      BoardId board = view.boardId();
      if (board == null) {
        throw new ResourceNotFoundException();
      }
      // (int) de PHP ; un compte inexistant et un non-membre sont indiscernables (E28).
      long requested = PhpValues.toInt(body.raw("userId"));
      if (!cards.lockMembership(board, requested)) {
        throw new ValidationException(DomainMessages.ASSIGNEE_NOT_MEMBER);
      }
      UserId assignee = new UserId((int) requested);
      CardState state = cards.lock(card).orElseThrow(ResourceNotFoundException::new);
      String assigneeName =
          users
              .findById(assignee)
              .map(UserSummary::name)
              .orElseThrow(() -> new ValidationException(DomainMessages.ASSIGNEE_NOT_MEMBER));
      if (cards.isAssigned(card, assignee)) {
        cards.unassign(card, assignee);
        activities.write(card, caller, "member_removed", name(assigneeName));
      } else {
        cards.assign(card, assignee);
        activities.write(card, caller, "member_added", name(assigneeName));
        if (!assignee.equals(caller)) {
          String actorName = users.findById(caller).map(UserSummary::name).orElse("Quelqu'un");
          outbox.append(
              new NotificationRequested(
                  UUID.randomUUID(),
                  NotificationType.CARD_ASSIGNED,
                  caller,
                  List.of(assignee),
                  NotificationTexts.cardAssigned(actorName, state.title()),
                  board,
                  card));
        }
      }
      return reads.detail(card).orElseThrow(ResourceNotFoundException::new);
    });
  }

  private static Map<String, @Nullable Object> name(String name) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("name", name);
    return data;
  }
}
