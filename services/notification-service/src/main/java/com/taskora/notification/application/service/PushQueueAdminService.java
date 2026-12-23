package com.taskora.notification.application.service;

import com.taskora.notification.application.port.in.AdministerPushQueueUseCase;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort;

/** État et abandon de la file (N-ADR-13 point 9). */
public final class PushQueueAdminService implements AdministerPushQueueUseCase {
  private final PushDeliveryQueuePort queue;

  /**
   * Crée le service.
   *
   * @param queue file
   */
  public PushQueueAdminService(PushDeliveryQueuePort queue) {
    this.queue = queue;
  }

  @Override
  public long countPending() {
    return queue.countPending();
  }

  @Override
  public int abandonPending() {
    return queue.abandonPending();
  }
}
