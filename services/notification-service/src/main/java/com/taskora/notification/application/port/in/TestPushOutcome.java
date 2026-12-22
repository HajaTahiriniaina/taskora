package com.taskora.notification.application.port.in;

/** Issue de {@code POST /api/push/test}. */
public enum TestPushOutcome {
  /** Bannière acceptée par le service push (200). */
  SENT,
  /** Endpoint inconnu ou d'un autre compte (404). */
  NOT_SUBSCRIBED,
  /** Service push non configuré, refus ou panne (400). */
  REFUSED
}
