package com.taskora.board.application.service;

import com.taskora.board.application.port.in.AbandonTrelloFilesUseCase;
import com.taskora.board.application.port.out.TrelloImportWritePort;
import com.taskora.board.application.port.out.TrelloImportWritePort.CardText;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.LeftOnTrelloSection;
import com.taskora.board.domain.model.TrelloLink;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * « Laisser sur Trello » (I-ADR-16) : cartes verrouillées par identifiant croissant, une
 * description à la fois en mémoire ; ni activité, ni notification, ni événement.
 */
public class AbandonTrelloFilesService implements AbandonTrelloFilesUseCase {
  private static final int MAX_DESCRIPTION_BYTES = 8 * 1024 * 1024;

  private final UnitOfWorkPort unitOfWork;
  private final TrelloImportWritePort writes;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transaction
   * @param writes cartes
   */
  public AbandonTrelloFilesService(UnitOfWorkPort unitOfWork, TrelloImportWritePort writes) {
    this.unitOfWork = unitOfWork;
    this.writes = writes;
  }

  @Override
  public void abandon(BoardId board, List<TrelloLink> links) {
    Map<Integer, List<TrelloLink>> byCard = new TreeMap<>();
    for (TrelloLink link : links) {
      byCard.computeIfAbsent(link.cardId(), id -> new ArrayList<>()).add(link);
    }
    unitOfWork.inTransaction(() -> {
      byCard.forEach((cardId, ofCard) -> append(board, cardId, ofCard, links));
      return Boolean.TRUE;
    });
  }

  private void append(BoardId board, int cardId, List<TrelloLink> ofCard, List<TrelloLink> all) {
    Optional<CardText> card = writes.lockCardText(cardId, MAX_DESCRIPTION_BYTES);
    if (card.isEmpty()) {
      return;
    }
    if (card.get().boardId() != board.value()) {
      int index = all.indexOf(ofCard.getFirst());
      throw new ValidationException(DomainMessages.invalidField("files[" + index + "].cardId"));
    }
    if (card.get().bytes() > MAX_DESCRIPTION_BYTES) {
      throw tooLarge();
    }
    Optional<String> next = LeftOnTrelloSection.append(card.get().description(), ofCard);
    if (next.isPresent()) {
      if (next.get().getBytes(StandardCharsets.UTF_8).length > MAX_DESCRIPTION_BYTES) {
        throw tooLarge();
      }
      writes.updateDescriptions(Map.of(cardId, next.get()));
    }
  }

  private static ValidationException tooLarge() {
    return new ValidationException(DomainMessages.invalidField("files"));
  }
}
