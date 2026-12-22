package com.taskora.notification.application.port.in;

import com.taskora.notification.domain.model.NotificationView;
import java.util.List;

/**
 * Corps de {@code GET /api/notifications}.
 *
 * @param unread toutes les non lues du compte
 * @param items les 40 plus récentes
 */
public record NotificationList(long unread, List<NotificationView> items) {}
