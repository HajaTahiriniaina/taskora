package com.taskora.gateway.errors;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayAnswers;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-009 — amont indisponible : 502 (connexion refusée), 504 (délai de réponse dépassé), 503
 * (aucun amont résoluble), corps exact {"error":"Erreur interne du serveur."}, sans nom d'hôte ni
 * trace (G-ADR-7). Les autres familles ne sont pas affectées ; une 5xx renvoyée par l'amont est
 * relayée telle quelle (SC-GW-002). Le délai de réponse est de 1 s en test (300 s en production).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UpstreamFailureTest {
  private static final byte[] BODY =
      "{\"error\":\"Erreur interne du serveur.\"}".getBytes(StandardCharsets.UTF_8);
  private static final String CLOSED_PORT = closedPort();

  /** Board refusé, attachment sans amont résoluble (port hors plage : format valide). */
  private static final GatewayFixture FIX =
      GatewayFixture.create(
          Map.of("BOARD", "127.0.0.1:" + CLOSED_PORT, "ATTACHMENT", "127.0.0.1:99999"));

  private static String closedPort() {
    try (ServerSocket s = new ServerSocket(0)) {
      return String.valueOf(s.getLocalPort());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private RawHttp.Response get(String path) {
    return RawHttp.send(port, "GET", path, FIX.bearer("camille@exemple.fr"));
  }

  private void assertGatewayError(RawHttp.Response r, int status) {
    assertThat(r.status()).isEqualTo(status);
    assertThat(r.body()).isEqualTo(BODY);
    assertThat(r.header("Content-Type")).startsWith("application/json");
    String everything = r.bodyText() + r.headers().stream().map(h -> h[0] + h[1]).toList();
    assertThat(everything)
        .doesNotContain("127.0.0.1")
        .doesNotContain("localhost")
        .doesNotContain(CLOSED_PORT)
        .doesNotContainIgnoringCase("refused")
        .doesNotContainIgnoringCase("exception")
        .doesNotContainIgnoringCase("netty")
        .doesNotContainIgnoringCase("reactor")
        .doesNotContainIgnoringCase("timeout")
        .doesNotContain(" at ")
        .doesNotContain("wiremock");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/api/boards",
        "/api/cards/1",
        "/api/boards/1/labels",
        "/api/comments/1",
        "/api/trash/cards/1"
      })
  @DisplayName(
      "SC-GW-009 — connexion refusée par l'amont : 502 au corps exact, sans nom d'hôte ni trace")
  void refusedConnectionGives502(String path) {
    assertGatewayError(get(path), 502);
  }

  @Test
  @DisplayName(
      "SC-GW-009 — un service refusé et un autre à port hors plage n'affectent pas les autres services")
  void otherServicesAreUnaffected() {
    assertGatewayError(get("/api/boards"), 502);
    assertGatewayError(get("/api/attachments/1/content"), 503);

    assertThat(get("/api/me").bodyText()).isEqualTo("IDENTITY");
    assertThat(get("/api/notifications").bodyText()).isEqualTo("NOTIFICATION");
    assertThat(get("/api/import/trello").bodyText()).isEqualTo("IMPORT");
    assertGatewayError(get("/api/boards"), 502);
  }

  @Test
  @DisplayName(
      "SC-GW-009 — délai de réponse dépassé : 504 au corps exact, avant la fin du délai de l'amont")
  void slowUpstreamGives504() {
    FIX.server("NOTIFICATION")
        .stubFor(
            any(anyUrl())
                .atPriority(1)
                .willReturn(aResponse().withStatus(200).withBody("tard").withFixedDelay(5000)));
    long start = System.nanoTime();

    RawHttp.Response r = get("/api/notifications");
    long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

    assertGatewayError(r, 504);
    assertThat(elapsedMillis)
        .as("répondu au délai configuré, pas à celui de l'amont")
        .isLessThan(4000);
    assertThat(get("/api/me").bodyText()).as("autres services intacts").isEqualTo("IDENTITY");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/api/attachments/1/content",
        "/api/cards/1/attachments",
        "/api/attachments/1/preview"
      })
  @DisplayName(
      "SC-GW-009 — aucun amont résoluble pour la route (port hors plage) : 503 au corps exact")
  void unresolvableUpstreamGives503(String path) {
    assertGatewayError(get(path), 503);
    assertThat(get("/api/me").bodyText()).as("identity intact").isEqualTo("IDENTITY");
  }

  @Test
  @DisplayName(
      "SC-GW-009, SC-RETRAIT-007, SC-RETRAIT-009 — plus d'amont par défaut : santé et route inconnue rendues par la gateway, aucun amont appelé")
  void routesWithoutServiceNeedNoUpstream() {
    GatewayAnswers.assertHealthy(
        RawHttp.send(port, "GET", "/api/health"), "GET", "GET /api/health");
    GatewayAnswers.assertNotFound(get("/api/inconnu"), "GET", "GET /api/inconnu");
    assertThat(FIX.totalHits()).isZero();
  }

  @Test
  @DisplayName(
      "SC-GW-009 — 502, 503 et 504 renvoyés par l'amont lui-même sont relayés à l'identique (statut, en-têtes, corps)")
  void upstreamOwnServerErrorsAreRelayedAsIs() {
    int[] statuses = {502, 503, 504};
    for (int status : statuses) {
      FIX.server("IDENTITY")
          .stubFor(
              any(anyUrl())
                  .atPriority(1)
                  .willReturn(
                      aResponse()
                          .withStatus(status)
                          .withHeader("Content-Type", "text/html; charset=UTF-8")
                          .withHeader("Retry-After", "7")
                          .withHeader("X-Upstream", "amont-" + status)
                          .withBody("<p>amont " + status + "</p>")));

      RawHttp.Response r = get("/api/me");

      assertThat(r.status()).isEqualTo(status);
      assertThat(r.bodyText()).isEqualTo("<p>amont " + status + "</p>");
      assertThat(r.header("Retry-After")).isEqualTo("7");
      assertThat(r.header("X-Upstream")).isEqualTo("amont-" + status);
      assertThat(r.header("Content-Type")).isEqualTo("text/html; charset=UTF-8");
    }
  }
}
