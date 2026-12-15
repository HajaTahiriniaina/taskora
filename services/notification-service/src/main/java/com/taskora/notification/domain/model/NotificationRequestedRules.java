package com.taskora.notification.domain.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Règles du corps {@code NotificationRequested/v1} (NF10, C-NF10, EN9). */
public final class NotificationRequestedRules {

  /** Ancré par {@code matches()} : pas de saut de ligne final (EN9). */
  private static final Pattern UUID =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

  private static final List<String> REQUIRED =
      List.of("eventId", "type", "actorId", "recipientIds", "message");
  private static final int MAX_RECIPIENTS = 500;
  private static final int MAX_MESSAGE_LENGTH = 500;

  private NotificationRequestedRules() {}

  /** Résultat du contrôle d'un corps. */
  public sealed interface Outcome {}

  /**
   * Corps accepté.
   *
   * @param eventId identifiant en minuscules
   * @param type type
   * @param actorId acteur
   * @param recipientIds destinataires tels que reçus (dédoublonnés plus tard)
   * @param message texte
   * @param boardId tableau
   * @param cardId carte
   */
  public record Accepted(
      String eventId,
      NotificationType type,
      @Nullable Long actorId,
      List<Long> recipientIds,
      String message,
      @Nullable Long boardId,
      @Nullable Long cardId)
      implements Outcome {}

  /**
   * Corps refusé (400).
   *
   * @param message message exact
   */
  public record Rejected(String message) implements Outcome {}

  /**
   * Contrôle le corps.
   *
   * @param body corps JSON décodé ({@code Map} pour un objet ; {@code Integer}, {@code Long},
   *     {@code BigInteger} pour les entiers ; {@code Double} pour les flottants)
   * @return résultat
   */
  public static Outcome validate(@Nullable Object body) {
    if (!(body instanceof Map<?, ?> data)) {
      return new Rejected("JSON invalide.");
    }
    // Toutes les présences sont contrôlées avant la première validité (C-NF10).
    for (String field : REQUIRED) {
      Object value = data.get(field);
      boolean nullAllowed = "actorId".equals(field) && data.containsKey(field);
      if ((value == null && !nullAllowed) || "".equals(value)) {
        return new Rejected("Le champ \"" + field + "\" est obligatoire.");
      }
    }
    if (!(data.get("eventId") instanceof String eventId) || !UUID.matcher(eventId).matches()) {
      return invalid("eventId");
    }
    NotificationType type = type(data.get("type"));
    if (type == null) {
      return invalid("type");
    }
    Object rawActor = data.get("actorId");
    Long actorId = id(rawActor);
    if (rawActor != null && actorId == null) {
      return invalid("actorId");
    }
    List<Long> recipientIds = recipients(data.get("recipientIds"));
    if (recipientIds == null) {
      return invalid("recipientIds");
    }
    if (!(data.get("message") instanceof String message)
        || message.codePointCount(0, message.length()) > MAX_MESSAGE_LENGTH) {
      return invalid("message");
    }
    Object rawBoard = data.get("boardId");
    Long boardId = id(rawBoard);
    if (rawBoard != null && boardId == null) {
      return invalid("boardId");
    }
    Object rawCard = data.get("cardId");
    Long cardId = id(rawCard);
    if (rawCard != null && cardId == null) {
      return invalid("cardId");
    }
    return new Accepted(
        eventId.toLowerCase(Locale.ROOT), type, actorId, recipientIds, message, boardId, cardId);
  }

  private static Rejected invalid(String field) {
    return new Rejected("Le champ \"" + field + "\" est invalide.");
  }

  private static @Nullable NotificationType type(@Nullable Object value) {
    for (NotificationType type : NotificationType.values()) {
      if (type.value().equals(value)) {
        return type;
      }
    }
    return null;
  }

  /** Entier strictement positif, sinon nul ; au-delà de {@code long}, PHP lit un flottant. */
  private static @Nullable Long id(@Nullable Object value) {
    if (value instanceof Integer || value instanceof Long) {
      long id = ((Number) value).longValue();
      return id >= 1 ? id : null;
    }
    return null;
  }

  private static @Nullable List<Long> recipients(@Nullable Object value) {
    if (!(value instanceof List<?> list) || list.isEmpty() || list.size() > MAX_RECIPIENTS) {
      return null;
    }
    List<Long> ids = new ArrayList<>(list.size());
    for (Object item : list) {
      Long id = id(item);
      if (id == null) {
        return null;
      }
      ids.add(id);
    }
    return List.copyOf(ids);
  }
}
