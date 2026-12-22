package com.taskora.notification.application.port.out;

import java.time.LocalDateTime;

/** Reçu partagé {@code taskora.internal_event_receipt}. */
public interface EventReceiptPort {
  /** Insère le reçu ; faux s'il existe déjà (1062). */
  boolean record(String eventId, String type, LocalDateTime receivedAt);
}
