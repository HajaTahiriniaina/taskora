package com.taskora.board.application.service;

import com.taskora.board.application.port.in.ChecklistCommandsUseCase;
import com.taskora.board.application.port.in.ChecklistItemView;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.ChecklistCommandPort;
import com.taskora.board.application.port.out.ChecklistCommandPort.ItemState;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.ChecklistItemId;
import com.taskora.board.domain.model.ChildPositions;
import com.taskora.board.domain.model.RequiredText;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Checklist d'une carte ({@code CardController::addChecklistItem}, {@code ::updateChecklistItem},
 * {@code ::deleteChecklistItem} de Symfony, corrigés par E22, E23, E25). Ordre : politique d'accès
 * (hors transaction ; carte archivée permise) → corps → validation complète ({@code done}, puis
 * {@code content}) → transaction : verrou de la carte (ajout, position {@code max + 1}) ou de
 * l'élément ; historique {@code checklist_*} dans la même transaction.
 */
public class ChecklistCommandService implements ChecklistCommandsUseCase {
  private static final String CONTENT = "content";
  private static final String DONE = "done";
  private static final String ITEM = "item";
  private static final int CONTENT_MAX = 255;

  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final ChecklistCommandPort checklist;
  private final ActivityWriterPort activities;
  private final RequestBodyParser parser;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param access accès à la carte ou à l'élément
   * @param checklist écritures
   * @param activities historique
   * @param parser analyse du corps
   */
  public ChecklistCommandService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      ChecklistCommandPort checklist,
      ActivityWriterPort activities,
      RequestBodyParser parser) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.checklist = checklist;
    this.activities = activities;
    this.parser = parser;
  }

  @Override
  public ChecklistItemView add(UserId caller, CardId card, byte[] rawBody) {
    policy.requireMemberOfChild(access.card(card, caller));
    ParsedBody body = parser.parse(rawBody);
    String content = T3Bodies.required(body, CONTENT, CONTENT_MAX);
    return unitOfWork.inTransaction(() -> {
      if (!checklist.lockCard(card)) {
        throw new ResourceNotFoundException();
      }
      int position = ChildPositions.next(checklist.maxPosition(card));
      ChecklistItemId id = checklist.insert(card, content, position);
      activities.write(card, caller, "checklist_added", item(content));
      return new ChecklistItemView(id.value(), content, false, position);
    });
  }

  @Override
  public ChecklistItemView update(UserId caller, ChecklistItemId item, byte[] rawBody) {
    policy.requireMemberOfChild(access.checklistItem(item, caller));
    ParsedBody body = parser.parse(rawBody);
    Optional<Boolean> done = body.bool(DONE);
    Optional<String> content = body.has(CONTENT) ? Optional.of(content(body)) : Optional.empty();
    return unitOfWork.inTransaction(() -> {
      ItemState current = checklist.lock(item).orElseThrow(ResourceNotFoundException::new);
      boolean newDone = done.orElse(current.done());
      if (newDone != current.done()) {
        checklist.setDone(item, newDone);
        // Ancien contenu, même si content est renommé dans la même requête (parité).
        activities.write(
            current.card(),
            caller,
            newDone ? "checklist_done" : "checklist_undone",
            item(current.content()));
      }
      String newContent = content.orElse(current.content());
      if (!newContent.equals(current.content())) {
        checklist.setContent(item, newContent);
      }
      return new ChecklistItemView(item.value(), newContent, newDone, current.position());
    });
  }

  @Override
  public void delete(UserId caller, ChecklistItemId item) {
    policy.requireMemberOfChild(access.checklistItem(item, caller));
    unitOfWork.inTransaction(() -> {
      ItemState current = checklist.lock(item).orElseThrow(ResourceNotFoundException::new);
      activities.write(current.card(), caller, "checklist_removed", item(current.content()));
      checklist.delete(item);
      return item;
    });
  }

  /** {@code content} présent : {@code null} ou vide → obligatoire ; non chaîne → E22. */
  private static String content(ParsedBody body) {
    @Nullable Object raw = body.raw(CONTENT);
    if (raw != null && !(raw instanceof String)) {
      throw new ValidationException(DomainMessages.notString(CONTENT));
    }
    return RequiredText.of(CONTENT, raw == null ? "" : (String) raw, CONTENT_MAX);
  }

  /** {@code {item}} de l'historique. */
  private static Map<String, @Nullable Object> item(String content) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put(ITEM, content);
    return data;
  }
}
