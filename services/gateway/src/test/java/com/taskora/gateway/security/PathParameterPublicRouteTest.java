package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-004 — un paramètre de chemin ({@code ..;}) ne fait pas passer une route protégée pour
 * publique : sans jeton, 401 et aucun appel à l'amont.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PathParameterPublicRouteTest {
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
  @ValueSource(
      strings = {
        "/api/auth/..;/me",
        "/api/auth/..;x=1/me",
        "/api/auth/%2e%2e;/me",
        "/api/auth/..%3B/me",
        "/api/health/..;/me"
      })
  @DisplayName("SC-GW-004 — « ..; » sous un préfixe public : jeton exigé, rien à l'amont")
  void pathParameterDoesNotMakeARoutePublic(String target) {
    RawHttp.Response r = RawHttp.send(port, "GET", target);

    assertThat(r.status()).isEqualTo(401);
    assertThat(FIX.totalHits()).isZero();
  }
}
