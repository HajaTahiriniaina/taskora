package com.taskora.notification.application.port.in;

import com.taskora.notification.domain.model.NotificationRequestedRules;

/** T3 : création interne ({@code POST /internal/notifications}, N-ADR-13 point 2). */
public interface CreateNotificationsUseCase {
  /** Nombre de notifications créées ; 0 si le reçu existe déjà ou si le parent a disparu. */
  int create(NotificationRequestedRules.Accepted request);
}
