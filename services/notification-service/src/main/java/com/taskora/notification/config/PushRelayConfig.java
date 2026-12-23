package com.taskora.notification.config;

import com.taskora.notification.adapter.in.scheduling.PushPurgeScheduler;
import com.taskora.notification.adapter.in.scheduling.PushRelayScheduler;
import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.application.port.in.PurgePushDeliveriesUseCase;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Relais et purge planifiés : seulement dans le service, jamais dans un mode en ligne de commande.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class PushRelayConfig {

  /** Actif sauf {@code NOTIFICATION_PUSH_RELAY_ENABLED=false} (N-ADR-13 point 8). */
  @Bean
  PushRelayScheduler pushRelayScheduler(DeliverPendingPushUseCase relay, Environment environment) {
    boolean disabled =
        Boolean.FALSE.equals(
            environment.getProperty("notification.push.relay.enabled", Boolean.class));
    return new PushRelayScheduler(relay, !disabled);
  }

  @Bean
  PushPurgeScheduler pushPurgeScheduler(PurgePushDeliveriesUseCase purge) {
    return new PushPurgeScheduler(purge);
  }
}
