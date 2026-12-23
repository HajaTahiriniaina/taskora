package com.taskora.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** G-ADR-8 : interrupteur E9 ACTIVÉ en G0 — propriété liée, mais aucun filtre, donc aucun 429. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"gateway.login-limit.enabled=true", "GATEWAY_LOGIN_LIMIT_ENABLED=true"})
class LoginLimitSwitchEnabledNoOpTest {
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
      "SC-GW-007 / G-ADR-8 — interrupteur activé en G0 : propriété liée, 15 échecs consécutifs, aucun 429 ni Retry-After")
  void enablingTheSwitchChangesNothingInG0() {
    FIX.server("IDENTITY_UPSTREAM")
        .stubFor(
            WireMock.post(WireMock.urlEqualTo("/api/auth/login"))
                .atPriority(1)
                .willReturn(
                    WireMock.aResponse()
                        .withStatus(401)
                        .withBody("{\"code\":401,\"message\":\"Invalid credentials.\"}")));

    assertThat(environment.getProperty("gateway.login-limit.enabled", Boolean.class)).isTrue();
    for (int i = 0; i < 15; i++) {
      RawHttp.Response r =
          RawHttp.send(
              port, "POST", "/api/auth/login", "{\"email\":\"jane@example.test\"}".getBytes());

      assertThat(r.status()).as("tentative " + (i + 1)).isEqualTo(401);
      assertThat(r.hasHeader("Retry-After")).isFalse();
    }
    assertThat(FIX.server("IDENTITY_UPSTREAM").getAllServeEvents()).hasSize(15);
  }
}
