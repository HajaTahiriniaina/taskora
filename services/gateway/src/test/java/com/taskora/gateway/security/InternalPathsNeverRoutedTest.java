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
 * SC-GW-006 — /internal/** et /api/internal/** ne sont jamais routés vers un service (G-ADR-6 point
 * 5) : la comparaison porte sur le chemin décodé et normalisé, ce qui ferme %2F, //, /./, .. et
 * l'encodage de lettres. Un jeton valable est fourni pour que le refus vienne du chemin, pas du
 * jeton. Aucun des 13 amonts (WireMock) ne doit voir la requête ; la réponse n'est jamais un
 * succès.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InternalPathsNeverRoutedTest {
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

  static Stream<String> internalTargets() {
    return Stream.of(
        "/internal/invitations/claim",
        "/internal/notifications",
        "/internal/storage/x",
        "/internal/jwks.json",
        "/internal",
        "/internal/",
        "/api/internal",
        "/api/internal/",
        "/api/internal/invitations/claim",
        "/api/internal/notifications",
        "/api/internal/x?y=1",
        "//internal/invitations/claim",
        "/internal//invitations/claim",
        "/api//internal/notifications",
        "/api/internal//notifications",
        "/./internal/invitations/claim",
        "/api/./internal/notifications",
        "/api/boards/../internal/notifications",
        "/api/cards/1/../../internal/notifications",
        "/x/../internal/invitations/claim",
        "/api/%2e%2e/internal/notifications",
        "/api/%2E/internal/notifications",
        "/api/internal%2Fnotifications",
        "/api/internal%2fnotifications",
        "/api%2Finternal/notifications",
        "/api%2finternal%2fnotifications",
        "/internal%2Finvitations/claim",
        "/%2Finternal/invitations/claim",
        "/api/%69nternal/notifications",
        "/api/inter%6Eal/notifications",
        "/%69nternal/invitations/claim",
        "/api/internal;x=1/notifications",
        "/api/%252e%252e/internal/x");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("internalTargets")
  @DisplayName(
      "SC-GW-006 — chemin interne (variantes encodées, //, .., %2F) : jamais relayé à un service")
  void internalPathNeverReachesAService(String target) {
    for (String method : new String[] {"GET", "POST", "DELETE"}) {
      RawHttp.Response r = RawHttp.send(port, method, target, FIX.bearer("camille@exemple.fr"));

      assertThat(r.status()).as(method + " " + target).isGreaterThanOrEqualTo(400);
    }
    assertThat(FIX.totalHits()).as("aucun service n'a reçu " + target).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("internalTargets")
  @DisplayName("SC-GW-006 — sans jeton non plus : aucun service atteint")
  void internalPathWithoutTokenNeverReachesAService(String target) {
    RawHttp.Response r = RawHttp.send(port, "GET", target);

    assertThat(r.status()).isGreaterThanOrEqualTo(400);
    assertThat(FIX.totalHits()).isZero();
  }

  @Test
  @DisplayName(
      "SC-GW-006 — hors /api/ la gateway répond 404 elle-même, corps vide (G-ADR-6 point 3)")
  void outsideApiIsAnEmptyNotFound() {
    for (String target : new String[] {"/", "/internal/x", "/uploads/x", "/index.html", "/apix"}) {
      RawHttp.Response r = RawHttp.send(port, "GET", target, FIX.bearer("camille@exemple.fr"));

      assertThat(r.status()).as(target).isEqualTo(404);
      assertThat(r.body()).as(target).isEmpty();
    }
    assertThat(FIX.totalHits()).isZero();
  }

  @Test
  @DisplayName(
      "SC-GW-006 — un chemin voisin légitime (/api/internals-not, /api/boards/internal) reste routé normalement")
  void similarLookingPathsAreStillRouted() {
    RawHttp.Response a =
        RawHttp.send(port, "GET", "/api/notifications/internal", FIX.bearer("camille@exemple.fr"));
    RawHttp.Response b = RawHttp.send(port, "GET", "/api/boards", FIX.bearer("camille@exemple.fr"));

    assertThat(a.status())
        .as("segment « internal » non initial : route notification")
        .isEqualTo(200);
    assertThat(a.bodyText()).isEqualTo("NOTIFICATION_T1_UPSTREAM");
    assertThat(b.status()).isEqualTo(200);
  }
}
