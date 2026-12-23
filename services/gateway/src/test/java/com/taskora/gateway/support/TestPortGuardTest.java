package com.taskora.gateway.support;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.reactive.context.ReactiveWebServerApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Le garde-fou lui-même. Aucun serveur n'est démarré et aucune connexion n'est ouverte. */
class TestPortGuardTest {

  @Test
  @DisplayName("garde-fou — viser 127.0.0.1:8080 échoue avant toute connexion")
  void aimingAtTheDeployedStackFails() {
    assertThatThrownBy(() -> RawHttp.send(8080, "GET", "/actuator/health"))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("127.0.0.1:8080");
    assertThatThrownBy(() -> RawHttp.head("GET", "/", 8080, -1)).isInstanceOf(AssertionError.class);
  }

  @Test
  @DisplayName("garde-fou — une application de test hors port 0 est refusée avant d'ouvrir un port")
  void fixedServerPortIsRefused() {
    assertThatThrownBy(() -> guard("8080")).hasMessageContaining("server.port=8080");
    assertThatCode(() -> guard("0")).doesNotThrowAnyException();
  }

  private static void guard(String port) {
    try (ReactiveWebServerApplicationContext context = new ReactiveWebServerApplicationContext()) {
      context
          .getEnvironment()
          .getPropertySources()
          .addFirst(new MapPropertySource("test", java.util.Map.of("server.port", port)));
      new EphemeralPortGuard().initialize(context);
    }
  }
}
