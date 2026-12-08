package com.taskora.board.application.service;

import com.taskora.board.application.port.in.LabelCommandsUseCase;
import com.taskora.board.application.port.in.LabelView;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.LabelCommandPort;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.LabelId;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.Optional;

/**
 * Étiquettes du tableau ({@code BoardController::addLabel}, {@code ListController::updateLabel} et
 * {@code ::deleteLabel} de Symfony, corrigés par E22). Ordre : politique d'accès (hors transaction,
 * B-ADR-15 point 4) → corps → validation complète → transaction (verrou de l'étiquette, état relu).
 * Aucune activité (D-T3-5 défaut a), aucune outbox.
 */
public class LabelCommandService implements LabelCommandsUseCase {
  /** Couleur d'une étiquette sans {@code color}. */
  static final String DEFAULT_COLOR = "#6366f1";

  private static final String NAME = "name";
  private static final int NAME_MAX = 60;

  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessQueryPort boardAccess;
  private final ChildAccessQueryPort access;
  private final LabelCommandPort labels;
  private final RequestBodyParser parser;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param boardAccess accès au tableau
   * @param access accès à l'étiquette
   * @param labels écritures
   * @param parser analyse du corps
   */
  public LabelCommandService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort access,
      LabelCommandPort labels,
      RequestBodyParser parser) {
    this.unitOfWork = unitOfWork;
    this.boardAccess = boardAccess;
    this.access = access;
    this.labels = labels;
    this.parser = parser;
  }

  @Override
  public LabelView create(UserId caller, BoardId board, byte[] rawBody) {
    policy.requireMember(boardAccess.load(board, caller));
    ParsedBody body = parser.parse(rawBody);
    String name = T3Bodies.required(body, NAME, NAME_MAX);
    String color = T3Bodies.color(body).orElse(DEFAULT_COLOR);
    return unitOfWork.inTransaction(
        () -> new LabelView(labels.insert(board, name, color).value(), name, color));
  }

  @Override
  public LabelView update(UserId caller, LabelId label, byte[] rawBody) {
    policy.requireMemberOfBoardChild(access.label(label, caller));
    ParsedBody body = parser.parse(rawBody);
    Optional<String> name =
        T3Bodies.presentString(body, NAME).map(n -> T3Bodies.required(body, NAME, NAME_MAX));
    Optional<String> color = T3Bodies.color(body);
    return unitOfWork.inTransaction(() -> {
      LabelView current = labels.lock(label).orElseThrow(ResourceNotFoundException::new);
      String newName = name.orElse(current.name());
      String newColor = color.orElse(current.color());
      if (!newName.equals(current.name()) || !newColor.equals(current.color())) {
        labels.update(label, newName, newColor);
      }
      return new LabelView(current.id(), newName, newColor);
    });
  }

  @Override
  public void delete(UserId caller, LabelId label) {
    policy.requireMemberOfBoardChild(access.label(label, caller));
    unitOfWork.inTransaction(() -> {
      labels.lock(label).orElseThrow(ResourceNotFoundException::new);
      labels.delete(label);
      return label;
    });
  }
}
