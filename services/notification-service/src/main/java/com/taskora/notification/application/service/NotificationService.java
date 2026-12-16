package com.taskora.notification.application.service;

import com.taskora.notification.application.port.in.CountUnreadQuery;
import com.taskora.notification.application.port.in.DeleteNotificationUseCase;
import com.taskora.notification.application.port.in.ListNotificationsQuery;
import com.taskora.notification.application.port.in.MarkAllReadUseCase;
import com.taskora.notification.application.port.in.MarkReadUseCase;
import com.taskora.notification.application.port.in.NotificationList;
import com.taskora.notification.application.port.out.NotificationCommandPort;
import com.taskora.notification.application.port.out.NotificationQueryPort;
import com.taskora.notification.domain.exception.ResourceNotFoundException;
import com.taskora.notification.domain.model.NotificationRow;
import com.taskora.notification.domain.model.NotificationView;
import java.time.ZoneId;
import java.util.List;

/**
 * Lecture et marquage des notifications du compte courant (N-ADR-2 point 2, N-ADR-11 point 3) :
 * seules les lignes de l'appelant sont vues, marquées ou supprimées ; inexistante et d'un autre
 * compte donnent la même {@link ResourceNotFoundException}. Aucune lecture de la corbeille, aucun
 * cache.
 */
public final class NotificationService
    implements ListNotificationsQuery,
        CountUnreadQuery,
        MarkReadUseCase,
        MarkAllReadUseCase,
        DeleteNotificationUseCase {
  static final int LIST_LIMIT = 40;

  private final NotificationQueryPort queries;
  private final NotificationCommandPort commands;
  private final ZoneId zone;

  /**
   * Crée le service.
   *
   * @param queries lecture
   * @param commands écriture
   * @param zone zone de présentation des dates (Europe/Paris)
   */
  public NotificationService(
      NotificationQueryPort queries, NotificationCommandPort commands, ZoneId zone) {
    this.queries = queries;
    this.commands = commands;
    this.zone = zone;
  }

  @Override
  public NotificationList list(long userId) {
    List<NotificationRow> rows = queries.latest(userId, LIST_LIMIT);
    long unread = queries.countUnread(userId);
    return new NotificationList(
        unread, rows.stream().map(r -> NotificationView.of(r, zone)).toList());
  }

  @Override
  public long countUnread(long userId) {
    return queries.countUnread(userId);
  }

  @Override
  public NotificationView markRead(long userId, int notificationId) {
    NotificationRow row =
        queries.findOwn(notificationId, userId).orElseThrow(ResourceNotFoundException::new);
    if (!commands.markRead(notificationId, userId)) {
      // Supprimée entre les deux requêtes.
      throw new ResourceNotFoundException();
    }
    NotificationRow read =
        new NotificationRow(
            row.id(),
            row.type(),
            row.message(),
            true,
            row.actor(),
            row.boardId(),
            row.boardTitle(),
            row.cardId(),
            row.createdAt());
    return NotificationView.of(read, zone);
  }

  @Override
  public void markAllRead(long userId) {
    commands.markAllRead(userId);
  }

  @Override
  public void delete(long userId, int notificationId) {
    if (!commands.delete(notificationId, userId)) {
      throw new ResourceNotFoundException();
    }
  }
}
