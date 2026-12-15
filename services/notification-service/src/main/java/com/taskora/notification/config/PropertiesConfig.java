package com.taskora.notification.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Configuration validée (N-ADR-7) : lue par ses noms dans l'{@link Environment}, refusée par {@link
 * ConfigurationGuard} avant toute connexion (la {@code DataSource} et l'envoi push en dépendent).
 */
@Configuration(proxyBeanMethods = false)
public class PropertiesConfig {

  @Bean
  NotificationProperties notificationProperties(Environment environment) {
    return ConfigurationGuard.validate(environment::getProperty);
  }
}
