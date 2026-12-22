package com.taskora.notification.application.tx;

import com.taskora.notification.application.port.in.CreateNotificationsUseCase;
import com.taskora.notification.application.port.out.DirectoryPort;
import com.taskora.notification.application.port.out.EventReceiptPort;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.NotificationCreationPort;
import com.taskora.notification.application.port.out.PushDeliveryEnqueuePort;
import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.application.port.out.VapidConfigPort;
import com.taskora.notification.domain.model.NotificationRequestedRules;

/** Création interne en une transaction, réveil après validation (N-ADR-13 point 2). Lot A. */
public final class CreateNotificationsTransactions implements CreateNotificationsUseCase {

  public CreateNotificationsTransactions(
      UnitOfWorkPort unitOfWork,
      EventReceiptPort receipts,
      DirectoryPort directory,
      NotificationCreationPort notifications,
      PushDeliveryEnqueuePort pushQueue,
      VapidConfigPort vapid,
      PushWakeUpPort wakeUp,
      LegacyClockPort clock) {}

  @Override
  public int create(NotificationRequestedRules.Accepted request) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
