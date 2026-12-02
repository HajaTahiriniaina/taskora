package com.taskora.board.application.service;

import com.taskora.board.application.port.out.CardEditorPort;
import com.taskora.board.application.port.out.CardEditorPort.AttachmentRef;
import com.taskora.board.application.port.out.ParsedBody;
import com.taskora.board.domain.exception.DomainMessages;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.CardActivityDiff.LabelSnapshot;
import com.taskora.board.domain.model.CardId;
import com.taskora.board.domain.model.DueDateInput;
import com.taskora.board.domain.model.PhpString;
import com.taskora.board.domain.model.PhpValues;
import com.taskora.board.domain.model.RichText;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Champs validés d'un {@code PATCH /api/cards/{id}} (SC-CARD-043). Les champs sont examinés dans
 * l'ordre fixe de {@code CardController::update} de Symfony, quel que soit l'ordre du corps :
 * {@code title}, {@code description}, {@code dueDate}, {@code completed}, {@code cover}, {@code
 * coverAttachmentId}, {@code priority}, {@code labelIds}. La première erreur est renvoyée ; rien
 * n'est écrit pendant l'analyse.
 *
 * @param title nouveau titre (rogné, 255 points de code), ou {@code null} s'il est absent
 * @param description description nettoyée demandée
 * @param dueDate échéance demandée, ou {@code null} si le champ est absent
 * @param completed achèvement demandé, ou {@code null} s'il est absent
 * @param cover couleur de couverture demandée (une couleur, même nulle, efface l'image)
 * @param coverImage image de couverture demandée ({@code null} = retrait de l'image)
 * @param priority priorité demandée, ou {@code null} si elle est absente
 * @param labels étiquettes demandées (du tableau de la carte), ou {@code null} si le champ est
 *     absent
 */
record CardPatch(
    @Nullable String title,
    Field<String> description,
    @Nullable DueDateInput dueDate,
    @Nullable Boolean completed,
    Field<String> cover,
    Field<AttachmentRef> coverImage,
    @Nullable String priority,
    @Nullable List<LabelSnapshot> labels) {

  private static final Set<String> PRIORITIES = Set.of("none", "low", "medium", "high", "urgent");
  private static final int TITLE_MAX = 255;
  private static final int COLOR_MAX = 20;

  /**
   * Champ facultatif d'un corps.
   *
   * @param <T> type de la valeur
   * @param present le champ est dans le corps
   * @param value valeur, sans signification si le champ est absent
   */
  record Field<T>(boolean present, @Nullable T value) {
    static <T> Field<T> absent() {
      return new Field<>(false, null);
    }

    static <T> Field<T> of(@Nullable T value) {
      return new Field<>(true, value);
    }
  }

  /**
   * Analyse et valide le corps.
   *
   * @param body corps JSON
   * @param board tableau de la carte (étiquettes)
   * @param card carte modifiée (une pièce jointe d'une autre carte est refusée)
   * @param editor lectures d'étiquettes et de pièces jointes
   * @param sanitizer nettoyeur HTML des descriptions
   * @return champs validés
   * @throws ValidationException premier champ invalide dans l'ordre de Symfony
   */
  static CardPatch parse(
      ParsedBody body,
      BoardId board,
      CardId card,
      CardEditorPort editor,
      UnaryOperator<String> sanitizer) {
    String title = title(body);
    Field<String> description = description(body, sanitizer);
    DueDateInput dueDate = body.has("dueDate") ? DueDateInput.parse(body.raw("dueDate")) : null;
    Boolean completed = body.bool("completed").orElse(null);
    Field<String> cover = cover(body);
    Field<AttachmentRef> coverImage = coverImage(body, card, editor);
    String priority = priority(body);
    List<LabelSnapshot> labels = body.has("labelIds") ? labels(body, board, editor) : null;
    return new CardPatch(
        title, description, dueDate, completed, cover, coverImage, priority, labels);
  }

  private static @Nullable String title(ParsedBody body) {
    Optional<String> raw = body.string("title");
    if (raw.isEmpty()) {
      return null;
    }
    String trimmed = PhpString.trim(raw.get());
    if (trimmed.isEmpty()) {
      throw new ValidationException(DomainMessages.required("title"));
    }
    return PhpString.truncate(trimmed, TITLE_MAX);
  }

  private static Field<String> description(ParsedBody body, UnaryOperator<String> sanitizer) {
    if (!body.has("description")) {
      return Field.absent();
    }
    Object raw = body.raw("description");
    if (raw != null && !(raw instanceof String)) {
      throw new ValidationException(DomainMessages.notString("description"));
    }
    return Field.of(RichText.clean((String) raw, sanitizer));
  }

  private static Field<String> cover(ParsedBody body) {
    if (!body.has("cover")) {
      return Field.absent();
    }
    Object raw = body.raw("cover");
    if (raw != null && !(raw instanceof String)) {
      throw new ValidationException(DomainMessages.notString("cover"));
    }
    String color = (String) raw;
    if (color == null || PhpValues.isFalsy(color)) {
      return Field.of(null);
    }
    if (PhpString.length(color) > COLOR_MAX) {
      throw new ValidationException(DomainMessages.INVALID_COLOR);
    }
    return Field.of(color);
  }

  private static Field<AttachmentRef> coverImage(
      ParsedBody body, CardId card, CardEditorPort editor) {
    if (!body.has("coverAttachmentId")) {
      return Field.absent();
    }
    Object raw = body.raw("coverAttachmentId");
    if (PhpValues.isFalsy(raw)) {
      return Field.of(null);
    }
    AttachmentRef attachment = editor.attachment(PhpValues.toInt(raw)).orElse(null);
    if (attachment != null && (!attachment.card().equals(card) || !attachment.isImage())) {
      throw new ValidationException(DomainMessages.COVER_MUST_BE_IMAGE);
    }
    return Field.of(attachment);
  }

  private static @Nullable String priority(ParsedBody body) {
    if (!body.has("priority")) {
      return null;
    }
    if (body.raw("priority") instanceof String priority && PRIORITIES.contains(priority)) {
      return priority;
    }
    throw new ValidationException(DomainMessages.INVALID_PRIORITY);
  }

  private static List<LabelSnapshot> labels(ParsedBody body, BoardId board, CardEditorPort editor) {
    List<Long> ids = new ArrayList<>();
    for (@Nullable Object id : PhpValues.toArray(body.raw("labelIds"))) {
      ids.add(PhpValues.toInt(id));
    }
    return ids.isEmpty() ? List.of() : editor.labelsOfBoard(board, ids);
  }
}
