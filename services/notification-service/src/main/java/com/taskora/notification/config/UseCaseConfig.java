package com.taskora.notification.config;

import com.taskora.notification.adapter.out.persistence.JdbcNotificationCommand;
import com.taskora.notification.adapter.out.persistence.JdbcNotificationQuery;
import com.taskora.notification.adapter.out.persistence.JdbcUserDirectory;
import com.taskora.notification.adapter.out.security.NimbusTokenVerifier;
import com.taskora.notification.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.notification.application.port.out.NotificationCommandPort;
import com.taskora.notification.application.port.out.NotificationQueryPort;
import com.taskora.notification.application.port.out.TokenVerifierPort;
import com.taskora.notification.application.port.out.UserDirectoryPort;
import com.taskora.notification.application.service.AuthenticatedUserResolver;
import com.taskora.notification.application.service.NotificationService;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assemblage des cas d'utilisation de T1 et de leurs adaptateurs sortants (N-ADR-11). */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class UseCaseConfig {

  @Bean
  NotificationQueryPort notificationQuery(JdbcClient jdbc) {
    return new JdbcNotificationQuery(jdbc);
  }

  @Bean
  NotificationCommandPort notificationCommand(JdbcClient jdbc) {
    return new JdbcNotificationCommand(jdbc);
  }

  @Bean
  NotificationService notificationService(
      NotificationQueryPort queries,
      NotificationCommandPort commands,
      NotificationProperties properties) {
    return new NotificationService(queries, commands, properties.legacyZone());
  }

  @Bean
  UserDirectoryPort userDirectory(JdbcClient jdbc) {
    return new JdbcUserDirectory(jdbc);
  }

  /** La clé publique n'est lue qu'au premier jeton présenté, jamais au démarrage. */
  @Bean
  TokenVerifierPort tokenVerifier(NotificationProperties properties, Clock clock) {
    return new NimbusTokenVerifier(
        () -> JwtPublicKeyLoader.load(properties.jwtPublicKeyPath()), clock);
  }

  @Bean
  ResolveAuthenticatedUserUseCase resolveAuthenticatedUser(
      TokenVerifierPort tokens, UserDirectoryPort users) {
    return new AuthenticatedUserResolver(tokens, users);
  }
}
