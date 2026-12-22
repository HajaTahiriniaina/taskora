package com.taskora.notification.application.port.out;

import java.util.List;

/** Écriture de la file dans la transaction des notifications (N-ADR-6 point 2). */
public interface PushDeliveryEnqueuePort {
  /**
   * Une ligne PENDING par destinataire ; instants UTC et expiration à 24 h posés par l'adaptateur.
   */
  void enqueue(List<Long> userIds, String payloadJson);
}
