package com.taskora.notification.config;

import com.taskora.notification.adapter.out.persistence.JdbcPushDeliveryQueue;
import com.taskora.notification.adapter.out.persistence.JdbcPushTargetQuery;
import com.taskora.notification.adapter.out.persistence.JdbcSchedulerLock;
import com.taskora.notification.adapter.out.persistence.LegacyClock;
import com.taskora.notification.application.port.in.AdministerPushQueueUseCase;
import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.application.port.in.PurgePushDeliveriesUseCase;
import com.taskora.notification.application.port.out.PushDeliveryQueuePort;
import com.taskora.notification.application.port.out.PushGatewayPort;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.application.port.out.PushTargetQueryPort;
import com.taskora.notification.application.port.out.SchedulerLockPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import com.taskora.notification.application.service.PushPurgeService;
import com.taskora.notification.application.service.PushQueueAdminService;
import com.taskora.notification.application.service.PushRelayService;
import com.taskora.notification.application.tx.PushQueueTransactions;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assemblage de la file push (N-ADR-13), commun au service et à {@code push-drain}. */
@Configuration(proxyBeanMethods = false)
public class PushDeliveryConfig {

  @Bean
  PushDeliveryQueuePort pushDeliveryQueue(JdbcClient jdbc, Clock clock) {
    return new JdbcPushDeliveryQueue(jdbc, clock);
  }

  @Bean
  PushTargetQueryPort pushTargets(JdbcClient jdbc) {
    return new JdbcPushTargetQuery(jdbc);
  }

  @Bean
  SchedulerLockPort schedulerLock(JdbcClient jdbc, Clock clock) {
    return new JdbcSchedulerLock(jdbc, clock);
  }

  @Bean
  DeliverPendingPushUseCase deliverPendingPush(
      UnitOfWorkPort unitOfWork,
      PushDeliveryQueuePort queue,
      PushSubscriptionPort subscriptions,
      PushTargetQueryPort targets,
      PushGatewayPort gateway,
      LegacyClock legacyClock,
      Clock clock) {
    return new PushRelayService(
        new PushQueueTransactions(unitOfWork, queue, subscriptions, legacyClock),
        targets,
        gateway,
        clock);
  }

  @Bean
  PurgePushDeliveriesUseCase purgePushDeliveries(
      PushDeliveryQueuePort queue, SchedulerLockPort lock, Clock clock) {
    return new PushPurgeService(queue, lock, clock);
  }

  @Bean
  AdministerPushQueueUseCase administerPushQueue(PushDeliveryQueuePort queue) {
    return new PushQueueAdminService(queue);
  }
}
