package com.taskora.identity.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import com.taskora.identity.IdentityServiceApplication;
import java.security.Security;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.springframework.boot.SpringApplication;

/**
 * D-DNS : réglages posés par {@code main}, exécuté dans la JVM de test sans base ni réseau (la JVM
 * neuve de {@link SymfonyDnsRecoveryTest} en vérifie l'effet). {@link Security} est simulé : les
 * propriétés de sécurité, globales à la JVM, restent dans leur état d'avant.
 */
class MainDnsSettingsTest {
  @Test
  @DisplayName("D-DNS main : un échec DNS n'est pas gardé, une réussite l'est 5 s")
  void mainSetsDnsCacheDurations() {
    String[] args = {"--server.port=0"};
    try (MockedConstruction<SpringApplication> spring = mockConstruction(SpringApplication.class);
        MockedStatic<Security> security = mockStatic(Security.class)) {
      IdentityServiceApplication.main(args);
      security.verify(() -> Security.setProperty("networkaddress.cache.negative.ttl", "0"));
      security.verify(() -> Security.setProperty("networkaddress.cache.ttl", "5"));
      security.verifyNoMoreInteractions();
      assertThat(spring.constructed()).hasSize(1);
      verify(spring.constructed().getFirst()).run(args);
    }
  }
}
