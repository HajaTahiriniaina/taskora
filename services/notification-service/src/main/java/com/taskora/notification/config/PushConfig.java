package com.taskora.notification.config;

import com.taskora.notification.adapter.out.push.VapidJwtSigner;
import com.taskora.notification.adapter.out.push.VapidKeys;
import java.time.Clock;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Signature VAPID à partir de la configuration validée ; absente sans clés. */
@Configuration(proxyBeanMethods = false)
public class PushConfig {
  private static final Logger LOG = LoggerFactory.getLogger(PushConfig.class);

  @Bean
  @Nullable VapidJwtSigner vapidJwtSigner(NotificationProperties properties, Clock clock) {
    String publicKey = properties.vapidPublicKey();
    String privateKey = properties.vapidPrivateKey();
    if (publicKey == null || privateKey == null) {
      LOG.warn("Web Push non configuré : VAPID_PUBLIC_KEY et VAPID_PRIVATE_KEY sont vides.");
      return null;
    }
    return new VapidJwtSigner(
        VapidKeys.of(publicKey, privateKey), properties.vapidSubject(), clock);
  }
}
