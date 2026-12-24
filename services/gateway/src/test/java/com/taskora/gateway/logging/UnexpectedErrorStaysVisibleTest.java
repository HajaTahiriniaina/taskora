package com.taskora.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Mono;

/**
 * SC-GW-011 (ordre de reprise R1) — faire taire les coupures ne doit pas faire taire une erreur
 * inattendue : elle reste journalisée, sans secret.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(UnexpectedErrorStaysVisibleTest.FailingFilter.class)
class UnexpectedErrorStaysVisibleTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @TestConfiguration
  static class FailingFilter {
    @Bean
    WebFilter unexpectedFailure() {
      return (exchange, chain) ->
          exchange.getRequest().getURI().getRawPath().endsWith("/boom")
              ? Mono.error(new IllegalStateException("panne inattendue"))
              : chain.filter(exchange);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @Test
  @DisplayName(
      "SC-GW-011 — erreur inattendue : une ligne WARN ou ERROR qui nomme l'exception, sans chaîne de requête ni jeton")
  void unexpectedErrorIsLogged() {
    try (LogCapture logs = new LogCapture()) {
      RawHttp.send(
          port, "GET", "/api/boards/boom?token=QUERYSECRET123", FIX.bearer("camille@exemple.fr"));

      assertThat(logs.events())
          .anyMatch(e ->
              e.getLevel().isGreaterOrEqual(Level.WARN)
                  && LogCapture.everything(e).contains("IllegalStateException"));
      assertThat(logs.all()).doesNotContain("QUERYSECRET123").doesNotContain("Bearer ey");
    }
  }
}
