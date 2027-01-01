package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.NginxRoutingOracle;
import com.taskora.gateway.support.RawHttp;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-MOB-022, 026 — routes des sessions mobiles : publiques, servies par identity, corps intact.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MobileSessionRoutesTest {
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

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/api/auth/refresh", "/api/auth/logout"})
  @DisplayName("SC-MOB-022, 026 — sans jeton ou avec un jeton expiré : relayé à identity")
  void publicAndRoutedToIdentity(String route) {
    byte[] body = "{\"refreshToken\":\"factice\"}".getBytes(StandardCharsets.UTF_8);

    RawHttp.Response anonymous = RawHttp.send(port, "POST", route, body);
    RawHttp.Response expired =
        RawHttp.send(
            port,
            "POST",
            route,
            body,
            "Authorization: Bearer " + FIX.tokens.expired("camille@exemple.fr"));

    assertThat(anonymous.status()).isEqualTo(200);
    assertThat(expired.status()).isEqualTo(200);
    assertThat(FIX.server("IDENTITY").getAllServeEvents())
        .hasSize(2)
        .allSatisfy(e -> {
          assertThat(e.getRequest().getUrl()).isEqualTo(route);
          assertThat(e.getRequest().getBody()).isEqualTo(body);
        });
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/api/auth/refresh", "/api/auth/logout"})
  @DisplayName("SC-MOB-022, 026 — nginx choisit aussi identity")
  void nginxAgrees(String route) {
    assertThat(NginxRoutingOracle.load().resolve("POST", route)).isEqualTo("IDENTITY");
  }
}
