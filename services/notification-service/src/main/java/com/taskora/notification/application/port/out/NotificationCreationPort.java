package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.model.NotificationType;
import java.time.LocalDateTime;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Insertion des notifications (une instruction). */
public interface NotificationCreationPort {
  /** Une ligne par destinataire, dans l'ordre de la liste. */
  void insertAll(
      NotificationType type,
      String message,
      @Nullable Long actorId,
      List<Long> recipientIds,
      @Nullable Long boardId,
      @Nullable Long cardId,
      LocalDateTime createdAt);
}
