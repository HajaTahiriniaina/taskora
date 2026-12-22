package com.taskora.notification.config;

import com.taskora.notification.adapter.out.persistence.JdbcDirectory;
import com.taskora.notification.adapter.out.persistence.JdbcEventReceipt;
import com.taskora.notification.adapter.out.persistence.JdbcNotificationCreation;
import com.taskora.notification.adapter.out.persistence.JdbcPushDeliveryEnqueue;
import com.taskora.notification.application.port.in.CreateNotificationsUseCase;
import com.taskora.notification.application.port.out.DirectoryPort;
import com.taskora.notification.application.port.out.EventReceiptPort;
import com.taskora.notification.application.port.out.LegacyClockPort;
import com.taskora.notification.application.port.out.NotificationCreationPort;
import com.taskora.notification.application.port.out.PushDeliveryEnqueuePort;
import com.taskora.notification.application.port.out.PushWakeUpPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.application.port.out.VapidConfigPort;
import com.taskora.notification.application.tx.CreateNotificationsTransactions;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assemblage de la création interne de T3 (N-ADR-13 point 2). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class InternalNotificationConfig {

  @Bean
  EventReceiptPort eventReceipts(JdbcClient jdbc) {
    return new JdbcEventReceipt(jdbc);
  }

  @Bean
  DirectoryPort directory(JdbcClient jdbc) {
    return new JdbcDirectory(jdbc);
  }

  @Bean
  NotificationCreationPort notificationCreation(JdbcClient jdbc) {
    return new JdbcNotificationCreation(jdbc);
  }

  @Bean
  PushDeliveryEnqueuePort pushDeliveryEnqueue(JdbcClient jdbc, Clock clock) {
    return new JdbcPushDeliveryEnqueue(jdbc, clock);
  }

  /** Sans relais, le réveil ne fait rien. */
  @Bean
  CreateNotificationsUseCase createNotifications(
      UnitOfWorkPort unitOfWork,
      EventReceiptPort receipts,
      DirectoryPort directory,
      NotificationCreationPort notifications,
      PushDeliveryEnqueuePort pushQueue,
      VapidConfigPort vapid,
      ObjectProvider<PushWakeUpPort> wakeUp,
      LegacyClockPort clock) {
    return new CreateNotificationsTransactions(
        unitOfWork,
        receipts,
        directory,
        notifications,
        pushQueue,
        vapid,
        wakeUp.getIfAvailable(() -> () -> {}),
        clock);
  }
}
