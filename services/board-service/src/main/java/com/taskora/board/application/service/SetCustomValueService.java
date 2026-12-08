package com.taskora.board.application.service;

import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.SetCustomValueUseCase;
import com.taskora.board.application.port.out.ActivityWriterPort;
import com.taskora.board.application.port.out.CardReadModelPort;
import com.taskora.board.application.port.out.ChildAccessQueryPort;
import com.taskora.board.application.port.out.CustomValuePort;
import com.taskora.board.application.port.out.CustomValuePort.FieldDefinition;
import com.taskora.board.application.port.out.CustomValuePort.StoredValue;
import com.taskora.board.application.port.out.RequestBodyParser;
import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import com.taskora.board.domain.exception.ResourceNotFoundException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.CustomFieldId;
import com.taskora.board.domain.model.CustomFieldType;
import com.taskora.board.domain.model.CustomValueNormalizer;
import com.taskora.board.domain.model.UserId;
import com.taskora.board.domain.policy.BoardAccessPolicy;
import com.taskora.board.domain.policy.ChildAccessView;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Valeur d'un champ sur une carte ({@code CardController::setCustomValue} de Symfony, corrigé par
 * E12, U13, E26, H1, H2, H4, H5 et §1.4 point 7). Ordre : accès à la carte (hors transaction) →
 * champ (inexistant : {@code Ressource introuvable.} ; d'un autre tableau : {@code Champ
 * introuvable sur ce tableau.}) → analyse du corps → transaction : {@code card} FOR UPDATE, champ
 * {@code LOCK IN SHARE MODE} (type et options relus, aucun cache), normalisation, valeur du couple
 * FOR UPDATE, puis écriture et historique <b>seulement si l'écriture est effective</b> (E26) ;
 * réponse : fiche complète. Rejeu en plus sur 1062 (contrainte unique du couple) et sur 1452 de la
 * seule clé {@code custom_field_value.field_id} (champ supprimé par Symfony) ; toute autre 1452 est
 * définitive.
 */
public class SetCustomValueService implements SetCustomValueUseCase {
  /** 404 : champ d'un autre tableau (H5, D-T3-3 défaut a). */
  static final String FIELD_OF_ANOTHER_BOARD = "Champ introuvable sur ce tableau.";

  private static final Set<ExtraRetry> RETRY =
      Set.of(ExtraRetry.CUSTOM_VALUE_DUPLICATE, ExtraRetry.FOREIGN_KEY);

  private final UnitOfWorkPort unitOfWork;
  private final ChildAccessQueryPort access;
  private final CustomValuePort values;
  private final ActivityWriterPort activities;
  private final CardReadModelPort reads;
  private final RequestBodyParser parser;
  private final BoardAccessPolicy policy = new BoardAccessPolicy();

  /**
   * Assemble le cas d'utilisation.
   *
   * @param unitOfWork transactions
   * @param access accès à la carte
   * @param values champs et valeurs
   * @param activities historique
   * @param reads fiche renvoyée
   * @param parser analyse du corps
   */
  public SetCustomValueService(
      UnitOfWorkPort unitOfWork,
      ChildAccessQueryPort access,
      CustomValuePort values,
      ActivityWriterPort activities,
      CardReadModelPort reads,
      RequestBodyParser parser) {
    this.unitOfWork = unitOfWork;
    this.access = access;
    this.values = values;
    this.activities = activities;
    this.reads = reads;
    this.parser = parser;
  }

  @Override
  public CardDetailView set(UserId caller, CardId card, CustomFieldId field, byte[] rawBody) {
    ChildAccessView view = access.card(card, caller);
    policy.requireMemberOfChild(view);
    BoardId board = boardOf(view);
    FieldDefinition definition = values.field(field).orElseThrow(ResourceNotFoundException::new);
    if (!definition.board().equals(board)) {
      throw new ResourceNotFoundException(FIELD_OF_ANOTHER_BOARD);
    }
    @Nullable Object value = parser.parse(rawBody).raw("value");
    return unitOfWork.inTransaction(RETRY, () -> write(caller, card, field, board, value));
  }

  private CardDetailView write(
      UserId caller, CardId card, CustomFieldId field, BoardId board, @Nullable Object value) {
    if (!values.lockCard(card)) {
      throw new ResourceNotFoundException();
    }
    FieldDefinition definition =
        values
            .lockField(field)
            .filter(f -> f.board().equals(board))
            .orElseThrow(ResourceNotFoundException::new);
    CustomFieldType type = CustomFieldType.fromCode(definition.type()).orElse(CustomFieldType.TEXT);
    CustomValueNormalizer.Result result =
        CustomValueNormalizer.normalize(type, definition.options(), value);
    Optional<StoredValue> current = values.lockValue(card, field);
    switch (result) {
      case CustomValueNormalizer.Clear clear -> {
        if (current.isPresent()) {
          values.delete(card, field);
          activities.write(card, caller, "field_cleared", data(definition.name(), null));
        }
      }
      case CustomValueNormalizer.Set set -> {
        if (current.isEmpty()) {
          values.insert(card, field, set.storedJson());
          activities.write(card, caller, "field_set", data(definition.name(), set.display()));
        } else if (!set.storedJson().equals(current.get().json())) {
          values.update(card, field, set.storedJson());
          activities.write(card, caller, "field_set", data(definition.name(), set.display()));
        }
      }
    }
    return reads.detail(card).orElseThrow(ResourceNotFoundException::new);
  }

  private static BoardId boardOf(ChildAccessView view) {
    BoardId board = view.boardId();
    if (board == null) {
      throw new ResourceNotFoundException();
    }
    return board;
  }

  /** {@code {field, value}} dans cet ordre (B-ADR-15 point 6). */
  private static Map<String, @Nullable Object> data(String field, @Nullable String value) {
    Map<String, @Nullable Object> data = new LinkedHashMap<>();
    data.put("field", field);
    data.put("value", value);
    return data;
  }
}
