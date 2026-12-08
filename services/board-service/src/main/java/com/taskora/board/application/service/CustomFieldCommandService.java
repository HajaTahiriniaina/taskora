package com.taskora.board.application.service;

import com.taskora.board.application.port.in.CustomFieldCommandsUseCase;
import com.taskora.board.application.port.in.CustomFieldView;
import com.taskora.board.application.port.out.BoardAccessQueryPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CustomFieldCommandPort;
import com.taskora.board.application.port.out.OptionIdGeneratorPort;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.domain.exception.BoardNotFoundException;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.ChildPositions;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.CustomFieldOptions;
import com.taskora.board.domain.model.CustomFieldType;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import java.util.Optional;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Champs personnalisés ({@code CustomFieldController} de Symfony, corrigé par E22, E23, E25, H3).
 * Ordre : politique d'accès (hors transaction) → corps → validation complète dans l'ordre du
 * contrat ({@code type}, {@code name}, {@code options}, {@code showOnCard}) → transaction. Création
 * sous le verrou de la ligne {@code board}, position {@code max + 1} ; modification et suppression
 * sous le verrou du champ. Aucune activité, aucune outbox.
 */
public class CustomFieldCommandService implements CustomFieldCommandsUseCase {
  /** 400 : type hors des six types (comparaison stricte, non-chaîne comprise). */
  static final String INVALID_TYPE = "Type de champ invalide.";

  private static final String NAME = "name";
  private static final String TYPE = "type";
  private static final String OPTIONS = "options";
  private static final String SHOW_ON_CARD = "showOnCard";
  private static final int NAME_MAX = 80;

  private final UnitOfWorkPort unitOfWork;
  private final BoardAccessQueryPort boardAccess;
  private final ChildAccessQueryPort access;
  private final CustomFieldCommandPort fields;
  private final RequestBodyParser parser;
  private final OptionIdGeneratorPort optionIds;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param boardAccess accès au tableau
   * @param access accès au champ
   * @param fields écritures
   * @param parser analyse du corps
   * @param optionIds identifiants des options sans {@code id}
   */
  public CustomFieldCommandService(
      UnitOfWorkPort unitOfWork,
      BoardAccessQueryPort boardAccess,
      ChildAccessQueryPort access,
      CustomFieldCommandPort fields,
      RequestBodyParser parser,
      OptionIdGeneratorPort optionIds) {
    this.unitOfWork = unitOfWork;
    this.boardAccess = boardAccess;
    this.access = access;
    this.fields = fields;
    this.parser = parser;
    this.optionIds = optionIds;
  }

  @Override
  public CustomFieldView create(UserId caller, BoardId board, byte[] rawBody) {
    policy.requireMember(boardAccess.load(board, caller));
    ParsedBody body = parser.parse(rawBody);
    @Nullable Object rawType = body.raw(TYPE);
    CustomFieldType type =
        rawType == null
            ? CustomFieldType.TEXT
            : CustomFieldType.fromJson(rawType)
                .orElseThrow(() -> new ValidationException(INVALID_TYPE));
    String name = T3Bodies.required(body, NAME, NAME_MAX);
    String options = CustomFieldOptions.clean(body.raw(OPTIONS), optionIds::next).toJson();
    boolean showOnCard = body.bool(SHOW_ON_CARD).orElse(true);
    return unitOfWork.inTransaction(() -> {
      if (!fields.lockBoard(board)) {
        throw new BoardNotFoundException();
      }
      int position = ChildPositions.next(fields.maxPosition(board));
      CustomFieldView field =
          new CustomFieldView(0, name, type.code(), options, showOnCard, position);
      CustomFieldId id = fields.insert(board, field);
      return new CustomFieldView(id.value(), name, type.code(), options, showOnCard, position);
    });
  }

  @Override
  public CustomFieldView update(UserId caller, CustomFieldId field, byte[] rawBody) {
    policy.requireMemberOfBoardChild(access.customField(field, caller));
    ParsedBody body = parser.parse(rawBody);
    Optional<String> name =
        T3Bodies.presentString(body, NAME).map(n -> T3Bodies.required(body, NAME, NAME_MAX));
    @Nullable Object rawOptions = body.raw(OPTIONS);
    Optional<String> options =
        rawOptions == null
            ? Optional.empty()
            : Optional.of(CustomFieldOptions.clean(rawOptions, optionIds::next).toJson());
    Optional<Boolean> showOnCard = body.bool(SHOW_ON_CARD);
    return unitOfWork.inTransaction(() -> {
      CustomFieldView current = fields.lock(field).orElseThrow(ResourceNotFoundException::new);
      CustomFieldView next =
          new CustomFieldView(
              current.id(),
              name.orElse(current.name()),
              current.type(),
              options.orElse(current.optionsJson()),
              showOnCard.orElse(current.showOnCard()),
              current.position());
      if (!next.equals(current)) {
        fields.update(next);
      }
      return next;
    });
  }

  @Override
  public void delete(UserId caller, CustomFieldId field) {
    policy.requireMemberOfBoardChild(access.customField(field, caller));
    unitOfWork.inTransaction(() -> {
      fields.lock(field).orElseThrow(ResourceNotFoundException::new);
      fields.delete(field);
      return field;
    });
  }
}
