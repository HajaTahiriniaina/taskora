package com.taskora.board.application.service;

import com.taskora.board.application.port.in.ApplyTrelloImportUseCase;
import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.TrelloImportWritePort;
import com.taskora.board.application.port.out.TrelloImportWritePort.Receipt;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.event.BoardCreated;
import com.taskora.board.domain.exception.ConflictException;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardLinkRewriter;
import com.taskora.board.domain.model.TrelloImportCommand;
import com.taskora.board.domain.model.TrelloImportCommand.Card;
import com.taskora.board.domain.model.TrelloImportCommand.Comment;
import com.taskora.board.domain.model.TrelloImportRules;
import com.taskora.board.domain.model.UserId;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Import Trello (I-ADR-10) : références contrôlées, puis une transaction dans l'ordre des verrous
 * de B-ADR-4 (reçu, droits, tableau et contenu, liens internes, outbox, résultat). Le travail est
 * rejouable en entier.
 */
public class ApplyTrelloImportService implements ApplyTrelloImportUseCase {
  private final UnitOfWorkPort unitOfWork;
  private final TrelloImportWritePort writes;
  private final OutboxPort outbox;
  private final Clock clock;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param writes écritures de l'import
   * @param outbox outbox transactionnelle
   * @param clock horloge
   */
  public ApplyTrelloImportService(
      UnitOfWorkPort unitOfWork, TrelloImportWritePort writes, OutboxPort outbox, Clock clock) {
    this.unitOfWork = unitOfWork;
    this.writes = writes;
    this.outbox = outbox;
    this.clock = clock;
  }

  @Override
  public Result apply(String idempotencyKey, String commandSha256, TrelloImportCommand command) {
    TrelloImportRules.check(command);
    return unitOfWork.inTransaction(() -> {
      Instant now = clock.instant();
      Receipt previous = writes.reserveReceipt(idempotencyKey, commandSha256, now).orElse(null);
      if (previous != null) {
        if (!previous.commandSha256().equals(commandSha256)) {
          throw new ConflictException(DomainMessages.IMPORT_KEY_REUSED);
        }
        return new Result(false, previous.boardId(), previous.cardLinks());
      }
      return write(idempotencyKey, command, now);
    });
  }

  private Result write(String idempotencyKey, TrelloImportCommand command, Instant now) {
    UserId owner = new UserId(command.ownerId());
    checkRights(owner, command.memberIds());
    TrelloImportRules.checkPeople(command);
    BoardId board = writes.insertBoard(command.board(), owner, command.cardSeq(), now);
    writes.insertMembers(board, owner, command.memberIds(), now);
    List<Integer> labelIds = writes.insertLabels(board, command.labels());
    List<Integer> listIds = writes.insertLists(board, command.lists());
    List<Card> cards = command.cards();
    List<Integer> cardIds = writes.insertCards(board, cards, listIds);
    writes.insertCardLabels(cards, cardIds, labelIds);
    writes.insertAssignees(cards, cardIds);
    writes.insertChecklistItems(cards, cardIds);

    Map<String, Long> byShortLink = new HashMap<>();
    for (int i = 0; i < cards.size(); i++) {
      String shortLink = cards.get(i).shortLink();
      if (shortLink != null) {
        byShortLink.put(shortLink, (long) cardIds.get(i));
      }
    }
    int links = 0;
    List<Comment> comments = new ArrayList<>(command.comments().size());
    for (Comment c : command.comments()) {
      var rewritten = CardLinkRewriter.rewrite(c.content(), board.value(), byShortLink::get);
      links += rewritten.count();
      String content = rewritten.text();
      comments.add(
          new Comment(
              c.card(),
              c.authorId(),
              c.externalAuthor(),
              content == null ? c.content() : content,
              c.createdAt()));
    }
    writes.insertComments(comments, cardIds);
    writes.insertActivities(command.activities(), cardIds);
    writes.insertFiles(board, command.files(), cardIds);

    Map<Integer, String> descriptions = new HashMap<>();
    for (int i = 0; i < cards.size(); i++) {
      var rewritten =
          CardLinkRewriter.rewrite(cards.get(i).description(), board.value(), byShortLink::get);
      String text = rewritten.text();
      if (rewritten.count() > 0 && text != null) {
        links += rewritten.count();
        descriptions.put(cardIds.get(i), text);
      }
    }
    writes.updateDescriptions(descriptions);
    outbox.append(new BoardCreated(UUID.randomUUID(), now, board, owner, owner));
    writes.completeReceipt(idempotencyKey, board, links);
    return new Result(true, board.value(), links);
  }

  private void checkRights(UserId owner, List<Integer> memberIds) {
    if (!writes.userExists(owner)) {
      throw new ValidationException(DomainMessages.invalidField("ownerId"));
    }
    Set<Integer> neighbours = writes.neighbours(owner);
    for (int i = 0; i < memberIds.size(); i++) {
      if (!neighbours.contains(memberIds.get(i))) {
        throw new ValidationException(DomainMessages.invalidField("memberIds[" + i + "]"));
      }
    }
  }
}
