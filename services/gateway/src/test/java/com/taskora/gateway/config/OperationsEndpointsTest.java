package com.taskora.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * G-ADR-9 / NF-GW-5 — santé /actuator/health (contrat gateway.yaml) ; seules health et info sont
 * exposées ; la santé n'est jamais relayée vers un amont ni soumise au jeton.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OperationsEndpointsTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  @Test
  @DisplayName(
      "SC-GW-009 / G-ADR-9 — /actuator/health : 200 {\"status\":\"UP\"}, sans jeton, sans appel amont")
  void healthIsUp() {
    RawHttp.Response r = RawHttp.send(port, "GET", "/actuator/health");

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText()).contains("\"status\":\"UP\"");
    assertThat(FIX.totalHits()).isZero();
  }

  static Stream<String> hiddenEndpoints() {
    return Stream.of(
        "/actuator/env",
        "/actuator/beans",
        "/actuator/metrics",
        "/actuator/gateway/routes",
        "/actuator/loggers",
        "/actuator/heapdump",
        "/actuator/configprops");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("hiddenEndpoints")
  @DisplayName(
      "G-ADR-9 — seuls health et info sont exposés : les autres points d'administration sont absents")
  void otherActuatorEndpointsAreNotExposed(String path) {
    RawHttp.Response r = RawHttp.send(port, "GET", path);

    assertThat(r.status()).isEqualTo(404);
    assertThat(r.bodyText()).doesNotContain("password").doesNotContain("secret");
  }
}
