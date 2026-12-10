package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.OutboxPort;
import com.taskora.board.application.port.out.PendingMessage;
import com.taskora.board.domain.event.BoardCreated;
import com.taskora.board.domain.event.BoardPurged;
import com.taskora.board.domain.event.CardPurged;
import com.taskora.board.domain.event.CommentPosted;
import com.taskora.board.domain.event.DomainEvent;
import com.taskora.board.domain.event.ListPurged;
import com.taskora.board.domain.event.MemberAdded;
import com.taskora.board.domain.event.MemberMentioned;
import com.taskora.board.domain.event.MemberRemoved;
import com.taskora.board.domain.event.MemberRoleChanged;
import com.taskora.board.domain.event.NotificationRequested;
import com.taskora.board.domain.event.PurgeTrigger;
import com.taskora.board.domain.event.StorageKeysReleased;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.UserId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Outbox {@code board.outbox_message} (B-ADR-5, board-migration.md §2) écrite dans la transaction
 * métier. Les notifications ({@code symfony-notifications}, {@code PENDING}) déclenchent une
 * livraison asynchrone juste après la validation ; les événements de domaine ({@code broker}) sont
 * écrits en {@code HELD} (U7-a). Instants en UTC.
 */
public class JdbcOutbox implements OutboxPort {
  static final String NOTIFICATIONS = "symfony-notifications";
  static final String STORAGE = "symfony-storage";
  static final String BROKER = "broker";

  /** Bail d'un message réservé par un relais (bien au-delà du délai de lecture de 3 s). */
  static final Duration LEASE = Duration.ofSeconds(30);

  private static final Logger LOG = LoggerFactory.getLogger(JdbcOutbox.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String DELIVERY_SCHEDULED = JdbcOutbox.class.getName() + ".delivery";

  private final JdbcClient jdbc;
  private final Clock clock;
  private final Runnable afterCommit;

  /**
   * Crée l'outbox.
   *
   * @param jdbc accès JDBC
   * @param clock horloge (UTC)
   * @param afterCommit livraison asynchrone, lancée une fois par transaction validée qui a écrit
   *     une notification
   */
  public JdbcOutbox(JdbcClient jdbc, Clock clock, Runnable afterCommit) {
    this.jdbc = jdbc;
    this.clock = clock;
    this.afterCommit = afterCommit;
  }

  @Override
  public void append(DomainEvent event) {
    Map<String, @Nullable Object> payload = new LinkedHashMap<>();
    String type = event.getClass().getSimpleName();
    payload.put("eventId", event.eventId().toString());
    payload.put("type", type);
    payload.put("version", 1);
    payload.put(
        "occurredAt",
        DateTimeFormatter.ISO_INSTANT.format(event.occurredAt().truncatedTo(ChronoUnit.SECONDS)));
    payload.put("boardId", event.boardId().value());
    payload.put("actorId", id(event.actorId()));
    switch (event) {
      case BoardCreated created -> payload.put("ownerId", created.ownerId().value());
      case MemberAdded added -> {
        payload.put("userId", added.userId().value());
        payload.put("role", added.role().value());
        payload.put("via", added.viaInvitation() ? "invitation" : "direct");
      }
      case MemberRoleChanged changed -> {
        payload.put("userId", changed.userId().value());
        payload.put("role", changed.role().value());
      }
      case MemberRemoved removed -> {
        payload.put("userId", removed.userId().value());
        payload.put("self", removed.self());
      }
      case CommentPosted posted -> {
        payload.put("cardId", posted.cardId().value());
        payload.put("commentId", posted.commentId().value());
        payload.put("attachmentIds", posted.attachmentIds());
      }
      case MemberMentioned mentioned -> {
        payload.put("cardId", mentioned.cardId().value());
        payload.put("commentId", mentioned.commentId().value());
        payload.put(
            "mentionedUserIds", mentioned.mentionedUserIds().stream().map(UserId::value).toList());
      }
      case CardPurged purged -> {
        payload.put("cardId", purged.cardId().value());
        payload.put("trigger", trigger(purged.trigger()));
      }
      case ListPurged purged -> {
        payload.put("listId", purged.listId().value());
        payload.put("cardCount", purged.cardCount());
        payload.put("trigger", trigger(purged.trigger()));
      }
      case BoardPurged purged -> {
        payload.put("listCount", purged.listCount());
        payload.put("cardCount", purged.cardCount());
        payload.put("trigger", trigger(purged.trigger()));
      }
      default -> {
        // BoardTrashed, BoardRestored : enveloppe seule.
      }
    }
    insert(
        event.eventId(),
        type,
        BROKER,
        event.boardId(),
        JSON.writeValueAsString(payload),
        event.occurredAt(),
        "HELD");
  }

  @Override
  public void append(NotificationRequested notification) {
    BoardId board = notification.boardId();
    if (board == null) {
      // Sans tableau dans la charge (member_removed), le tableau est passé explicitement.
      throw new IllegalArgumentException(
          "Notification sans tableau : utiliser append(notification, tableau)");
    }
    append(notification, board);
  }

  @Override
  public void append(NotificationRequested notification, BoardId aggregate) {
    Map<String, @Nullable Object> payload = new LinkedHashMap<>();
    payload.put("eventId", notification.eventId().toString());
    payload.put("type", notification.type().value());
    payload.put("actorId", id(notification.actorId()));
    payload.put("recipientIds", notification.recipientIds().stream().map(UserId::value).toList());
    payload.put("message", notification.message());
    payload.put("boardId", notification.boardId() == null ? null : notification.boardId().value());
    if (notification.cardId() != null) {
      payload.put("cardId", notification.cardId().value());
    }
    Instant now = clock.instant();
    insert(
        notification.eventId(),
        "NotificationRequested",
        NOTIFICATIONS,
        aggregate,
        JSON.writeValueAsString(payload),
        now,
        "PENDING");
    scheduleDeliveryAfterCommit();
  }

  @Override
  public void append(StorageKeysReleased released) {
    // Charge = contrat StorageKeysReleased (eventId, keys) : envoyée telle quelle à Symfony.
    Map<String, @Nullable Object> payload = new LinkedHashMap<>();
    payload.put("eventId", released.eventId().toString());
    payload.put("keys", released.keys());
    insert(
        released.eventId(),
        "StorageKeysReleased",
        STORAGE,
        released.boardId(),
        JSON.writeValueAsString(payload),
        released.occurredAt(),
        "PENDING");
    // Pas de livraison immédiate après validation : la libération des clés n'est pas urgente et
    // l'exécuteur de livraison est borné, une purge de nombreux éléments le saturerait ; le relais
    // planifié (5 s) s'en charge.
  }

  private static String trigger(PurgeTrigger trigger) {
    return trigger.name().toLowerCase(Locale.ROOT);
  }

  private void insert(
      UUID eventId,
      String type,
      String destination,
      BoardId aggregate,
      String payload,
      Instant occurredAt,
      String status) {
    LocalDateTime at = utc(occurredAt);
    jdbc.sql(
            "INSERT INTO board.outbox_message (event_id, type, destination, aggregate_id,"
                + " payload, occurred_at, available_at, status, attempts)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)")
        .param(eventId.toString())
        .param(type)
        .param(destination)
        .param(aggregate.value())
        .param(payload)
        .param(at)
        .param(at)
        .param(status)
        .update();
  }

  private void scheduleDeliveryAfterCommit() {
    if (!TransactionSynchronizationManager.isSynchronizationActive()
        || TransactionSynchronizationManager.hasResource(DELIVERY_SCHEDULED)) {
      return;
    }
    TransactionSynchronizationManager.bindResource(DELIVERY_SCHEDULED, Boolean.TRUE);
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            afterCommit.run();
          }

          @Override
          public void afterCompletion(int status) {
            TransactionSynchronizationManager.unbindResourceIfPossible(DELIVERY_SCHEDULED);
          }
        });
  }

  /**
   * Réserve un lot de messages dus : {@code SELECT … FOR UPDATE SKIP LOCKED} puis échéance
   * repoussée d'un bail ({@link #LEASE}) dans la même transaction. La livraison se fait ensuite
   * HORS transaction (aucun appel réseau pendant un verrou) ; un autre relais ne reprend le message
   * qu'après expiration du bail (rejeu idempotent par {@code eventId} côté Symfony).
   */
  @Override
  public List<PendingMessage> lockDue(Instant now, int limit) {
    // Jeton de bail = available_at posé, tronqué à la microseconde : l'égalité sur DATETIME(6)
    // échouerait sinon (B-ADR-17 point 7).
    Instant lease = now.plus(LEASE).truncatedTo(ChronoUnit.MICROS);
    List<PendingMessage> due =
        jdbc.sql(
                "SELECT id, event_id, type, destination, payload, attempts"
                    + " FROM board.outbox_message"
                    + " WHERE destination IN (?, ?) AND status = 'PENDING' AND available_at <= ?"
                    + " ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED")
            .param(NOTIFICATIONS)
            .param(STORAGE)
            .param(utc(now))
            .param(limit)
            .query((rs, n) ->
                new PendingMessage(
                    rs.getLong("id"),
                    UUID.fromString(SqlRows.text(rs, "event_id")),
                    SqlRows.text(rs, "type"),
                    SqlRows.text(rs, "destination"),
                    SqlRows.text(rs, "payload"),
                    rs.getInt("attempts"),
                    lease))
            .list();
    LocalDateTime leaseEnd = utc(lease);
    for (PendingMessage message : due) {
      jdbc.sql("UPDATE board.outbox_message SET available_at = ? WHERE id = ?")
          .param(leaseEnd)
          .param(message.id())
          .update();
    }
    return due;
  }

  @Override
  public boolean markDelivered(PendingMessage message, Instant at) {
    int updated =
        jdbc.sql(
                "UPDATE board.outbox_message SET status = 'DELIVERED', delivered_at = ?,"
                    + " attempts = attempts + 1, last_error = NULL"
                    + " WHERE id = ? AND status = 'PENDING' AND available_at = ?")
            .param(utc(at))
            .param(message.id())
            .param(utc(message.lease()))
            .update();
    return applied(updated, message);
  }

  @Override
  public boolean markFailed(PendingMessage message, String error) {
    int updated =
        jdbc.sql(
                "UPDATE board.outbox_message SET status = 'FAILED', attempts = attempts + 1,"
                    + " last_error = ? WHERE id = ? AND status = 'PENDING' AND available_at = ?")
            .param(error)
            .param(message.id())
            .param(utc(message.lease()))
            .update();
    return applied(updated, message);
  }

  @Override
  public boolean reschedule(PendingMessage message, Instant next, String error) {
    int updated =
        jdbc.sql(
                "UPDATE board.outbox_message SET available_at = ?, attempts = attempts + 1,"
                    + " last_error = ? WHERE id = ? AND status = 'PENDING' AND available_at = ?")
            .param(utc(next.truncatedTo(ChronoUnit.MICROS)))
            .param(error)
            .param(message.id())
            .param(utc(message.lease()))
            .update();
    return applied(updated, message);
  }

  /** 0 ligne : le bail a expiré et un autre relais a repris le message : abandon silencieux. */
  private static boolean applied(int updated, PendingMessage message) {
    if (updated == 0) {
      LOG.debug("Bail perdu sur le message d'outbox {} : abandon", message.id());
      return false;
    }
    return true;
  }

  @Override
  public int purgeDeliveredBefore(Instant before) {
    return jdbc.sql(
            "DELETE FROM board.outbox_message WHERE status = 'DELIVERED' AND delivered_at < ?")
        .param(utc(before))
        .update();
  }

  private static @Nullable Integer id(@Nullable UserId user) {
    return user == null ? null : user.value();
  }

  private static LocalDateTime utc(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
