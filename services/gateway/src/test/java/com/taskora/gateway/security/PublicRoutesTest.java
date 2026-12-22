package com.taskora.gateway.security;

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
 * SC-GW-004 — préfixes publics /api/auth et /api/health (G-ADR-6 point 1, comme access_control de
 * Symfony) : aucun filtrage JWT, un jeton invalide ou expiré n'y change rien. /api/health suit
 * l'amont par défaut (api:80) : on vérifie seulement que la gateway ne répond pas 401 elle-même.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PublicRoutesTest {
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

  static Stream<String> authorizationVariants() {
    return Stream.of(
        "",
        "Authorization: Bearer pas-un-jeton",
        "Authorization: Basic YWxhZGRpbg==",
        "Authorization: Bearer a.b.c",
        "Authorization: Bearer");
  }

  private String[] variants(String authorization) {
    return authorization.isEmpty() ? new String[0] : new String[] {authorization};
  }

  @ParameterizedTest(name = "[{0}]")
  @MethodSource("authorizationVariants")
  @DisplayName(
      "SC-GW-004 — POST /api/auth/login et /api/auth/register passent sans jeton valable, jusqu'à identity")
  void authRoutesAreNotFiltered(String authorization) {
    for (String route : new String[] {"/api/auth/login", "/api/auth/register"}) {
      FIX.resetAll();

      RawHttp.Response r =
          RawHttp.send(port, "POST", route, "{}".getBytes(), variants(authorization));

      assertThat(r.status()).as(route).isEqualTo(200);
      assertThat(r.bodyText()).isEqualTo("IDENTITY_UPSTREAM");
      assertThat(FIX.server("IDENTITY_UPSTREAM").getAllServeEvents()).hasSize(1);
    }
  }

  @Test
  @DisplayName("SC-GW-004 — jeton expiré ou falsifié sur /api/auth/login : ignoré, relayé")
  void expiredOrForgedTokensAreIgnoredOnLogin() {
    for (String token :
        new String[] {
          FIX.tokens.expired("camille@exemple.fr"),
          FIX.tokens.badSignature("camille@exemple.fr"),
          FIX.tokens.algNone("camille@exemple.fr")
        }) {
      RawHttp.Response r =
          RawHttp.send(
              port, "POST", "/api/auth/login", "{}".getBytes(), "Authorization: Bearer " + token);

      assertThat(r.status()).isEqualTo(200);
    }
    assertThat(FIX.server("IDENTITY_UPSTREAM").getAllServeEvents()).hasSize(3);
  }

  @ParameterizedTest(name = "[{0}]")
  @MethodSource("authorizationVariants")
  @DisplayName("SC-GW-004 — /api/health n'est jamais refusé par la gateway (pas de 401 Lexik)")
  void healthIsNotFiltered(String authorization) {
    for (String route : new String[] {"/api/health", "/api/health/ready"}) {
      RawHttp.Response r = RawHttp.send(port, "GET", route, variants(authorization));

      assertThat(r.status()).as(route).isNotEqualTo(401);
      assertThat(r.bodyText()).doesNotContain("JWT Token");
    }
  }

  @Test
  @DisplayName("SC-GW-004 — les routes voisines restent protégées (/api/me, /api/boards)")
  void neighbouringRoutesStayProtected() {
    assertThat(RawHttp.send(port, "GET", "/api/me").status()).isEqualTo(401);
    assertThat(RawHttp.send(port, "GET", "/api/boards").status()).isEqualTo(401);
    assertThat(FIX.totalHits()).isZero();
  }
}
