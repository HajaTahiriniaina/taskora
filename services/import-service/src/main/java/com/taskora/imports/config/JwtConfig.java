package com.taskora.imports.config;

import com.taskora.imports.adapter.out.security.JwtPublicKeyLoader;
import com.taskora.imports.adapter.out.security.NimbusTokenVerifier;
import com.taskora.imports.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.imports.application.port.out.TokenVerifierPort;
import com.taskora.imports.application.port.out.UserDirectoryPort;
import com.taskora.imports.application.service.AuthenticatedUserResolver;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Authentification de l'API (I-ADR-9) ; les commandes en ligne n'en ont pas besoin. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
public class JwtConfig {

  /**
   * La clé publique est chargée au démarrage, après les contrôles de configuration et du compte
   * MariaDB (I-ADR-9 point 2), pour ne pas masquer leurs messages.
   */
  @Bean
  @DependsOnDatabaseInitialization
  TokenVerifierPort tokenVerifier(ImportProperties properties) {
    RSAPublicKey key;
    try {
      key = JwtPublicKeyLoader.load(properties.jwtPublicKeyPath());
    } catch (IllegalStateException e) {
      throw new ConfigurationException("JWT_PUBLIC_KEY_PATH est illisible ou invalide.");
    }
    return new NimbusTokenVerifier(key, Clock.systemUTC());
  }

  @Bean
  ResolveAuthenticatedUserUseCase resolveAuthenticatedUser(
      TokenVerifierPort tokens, UserDirectoryPort users) {
    return new AuthenticatedUserResolver(tokens, users);
  }
}
