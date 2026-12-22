package com.taskora.notification.application.port.out;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * File {@code notification.push_delivery} (lot B). Proposition : aucun test n'en dépend, BackCodeur
 * peut l'ajuster ; les règles à tenir sont celles de N-ADR-13 points 4, 5 et 9.
 */
public interface PushDeliveryQueuePort {
  record Delivery(
      long id,
      long userId,
      @Nullable Long subscriptionId,
      String payloadJson,
      int attempts,
      Instant expiresAt) {}

  /** Lot réservé ; {@code token} = valeur d'{@code available_at} posée. */
  record Claim(Instant token, List<Delivery> deliveries) {}

  Claim claim(Instant now, Duration lease, int limit);

  /** Faux si le jeton est périmé (aucune écriture). */
  boolean complete(long id, Instant token);

  boolean reschedule(long id, Instant token, int attempts, Instant availableAt, String lastError);

  boolean fail(long id, Instant token, String lastError);

  void addChild(
      Delivery parent,
      long subscriptionId,
      String status,
      int attempts,
      Instant availableAt,
      @Nullable String lastError);

  int abandonPending();

  long countPending();

  int deleteFinishedBefore(Instant limit);
}
