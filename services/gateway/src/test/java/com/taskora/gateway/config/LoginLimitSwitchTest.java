package com.taskora.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * G-ADR-8 (interrupteur E9 de SC-GW-007) — en G0 les propriétés existent et sont liées, la valeur
 * par défaut est {@code false}, et il n'y a AUCUN filtre : même activé, aucun 429 n'est émis.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LoginLimitSwitchTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired Environment environment;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  @Test
  @DisplayName(
      "SC-GW-007 / G-ADR-8 — interrupteur gateway.login-limit.enabled désactivé par défaut, seuils 10 échecs / 15 min liés")
  void defaultsAreBound() {
    assertThat(environment.getProperty("gateway.login-limit.enabled", Boolean.class)).isFalse();
    assertThat(environment.getProperty("gateway.login-limit.max-failures", Integer.class))
        .isEqualTo(10);
    assertThat(environment.getProperty("gateway.login-limit.window", Duration.class))
        .isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  @DisplayName(
      "SC-GW-007 / G-ADR-8 — par défaut, 15 échecs de connexion consécutifs : aucun 429, identity appelée 15 fois")
  void noRateLimitByDefault() {
    FIX.server("IDENTITY_UPSTREAM")
        .stubFor(
            com.github.tomakehurst.wiremock.client.WireMock.post(
                    com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo("/api/auth/login"))
                .atPriority(1)
                .willReturn(
                    com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                        .withStatus(401)
                        .withBody("{\"code\":401,\"message\":\"Invalid credentials.\"}")));

    for (int i = 0; i < 15; i++) {
      RawHttp.Response r =
          RawHttp.send(
              port,
              "POST",
              "/api/auth/login",
              "{\"email\":\"jane@example.test\",\"password\":\"x\"}".getBytes());

      assertThat(r.status()).isEqualTo(401);
      assertThat(r.hasHeader("Retry-After")).isFalse();
    }
    assertThat(FIX.server("IDENTITY_UPSTREAM").getAllServeEvents()).hasSize(15);
  }
}
