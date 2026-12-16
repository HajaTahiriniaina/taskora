package com.taskora.notification.adapter.in.web;

import com.taskora.notification.application.port.in.AuthenticatedUser;
import com.taskora.notification.application.port.in.CountUnreadQuery;
import com.taskora.notification.application.port.in.DeleteNotificationUseCase;
import com.taskora.notification.application.port.in.ListNotificationsQuery;
import com.taskora.notification.application.port.in.MarkAllReadUseCase;
import com.taskora.notification.application.port.in.MarkReadUseCase;
import com.taskora.notification.application.port.in.NotificationList;
import com.taskora.notification.domain.model.NotificationView;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Les cinq routes de T1 ({@code ^/api/notifications(/.*)?$}). L'authentification précède le
 * contrôle de l'identifiant (EN4) ; les corps de requête sont ignorés.
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
  private final ListNotificationsQuery list;
  private final CountUnreadQuery count;
  private final MarkReadUseCase markRead;
  private final MarkAllReadUseCase markAllRead;
  private final DeleteNotificationUseCase delete;

  /**
   * Corps {@code {"unread": n}}.
   *
   * @param unread nombre de non lues
   */
  public record UnreadCount(long unread) {}

  /**
   * Crée le contrôleur.
   *
   * @param list liste
   * @param count compteur
   * @param markRead marquage d'une notification
   * @param markAllRead marquage de toutes
   * @param delete suppression
   */
  public NotificationController(
      ListNotificationsQuery list,
      CountUnreadQuery count,
      MarkReadUseCase markRead,
      MarkAllReadUseCase markAllRead,
      DeleteNotificationUseCase delete) {
    this.list = list;
    this.count = count;
    this.markRead = markRead;
    this.markAllRead = markAllRead;
    this.delete = delete;
  }

  /**
   * {@code GET /api/notifications}.
   *
   * @param me appelant
   * @return compteur et 40 plus récentes
   */
  @GetMapping
  public ResponseEntity<NotificationList> list(@AuthenticationPrincipal AuthenticatedUser me) {
    return json(list.list(me.id()));
  }

  /**
   * {@code GET /api/notifications/unread-count}.
   *
   * @param me appelant
   * @return compteur
   */
  @GetMapping("/unread-count")
  public ResponseEntity<UnreadCount> unreadCount(@AuthenticationPrincipal AuthenticatedUser me) {
    return json(new UnreadCount(count.countUnread(me.id())));
  }

  /**
   * {@code POST /api/notifications/read-all}.
   *
   * @param me appelant
   * @return {@code {"unread": 0}}
   */
  @PostMapping("/read-all")
  public ResponseEntity<UnreadCount> readAll(@AuthenticationPrincipal AuthenticatedUser me) {
    markAllRead.markAllRead(me.id());
    return json(new UnreadCount(0));
  }

  /**
   * {@code POST /api/notifications/{id}/read}.
   *
   * @param id identifiant brut
   * @param me appelant
   * @return notification marquée lue
   */
  @PostMapping("/{id}/read")
  public ResponseEntity<NotificationView> read(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me) {
    return json(markRead.markRead(me.id(), PathIdConverter.parse(id)));
  }

  /**
   * {@code DELETE /api/notifications/{id}}.
   *
   * @param id identifiant brut
   * @param me appelant
   * @return 204
   */
  @DeleteMapping("/{id}")
  public ResponseEntity<Void> delete(
      @PathVariable String id, @AuthenticationPrincipal AuthenticatedUser me) {
    delete.delete(me.id(), PathIdConverter.parse(id));
    return ResponseEntity.noContent()
        .header(HttpHeaders.CACHE_CONTROL, JsonResponses.NO_CACHE)
        .build();
  }

  private static <T> ResponseEntity<T> json(T body) {
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_JSON)
        .header(HttpHeaders.CACHE_CONTROL, JsonResponses.NO_CACHE)
        .body(body);
  }
}
