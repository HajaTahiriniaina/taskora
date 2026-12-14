package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.RawHttp.Response;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T1WebTestBase;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-040, 041 — pannes du stockage S3 simulées par WireMock sur {@code /content} : 403, 5xx,
 * délai dépassé, connexion refusée avant le premier octet → 500 JSON « Erreur interne du serveur. »
 * (parité) sans détail ; coupure après l'envoi des en-têtes → connexion interrompue, aucun 500
 * tardif (DV-13) ; l'émulateur arrêté ne rend pas le service malsain ({@code /actuator/health}
 * reste UP, aucune sonde du stockage).
 */
@ExtendWith(OutputCaptureExtension.class)
class StorageFailureIT extends T1WebTestBase {
  private static final String OBJECTS = "/" + T1Data.BUCKET + "/pfx/.*";
  private static final String ERROR_BODY = "{\"error\":\"Erreur interne du serveur.\"}";
  private static final WireMockServer WIRE =
      new WireMockServer(WireMockConfiguration.options().port(freePort()).bindAddress("127.0.0.1"));
  private static int attachmentId;

  static {
    WIRE.start();
  }

  /** Port fixe : l'émulateur arrêté puis relancé doit rester joignable à la même adresse. */
  private static int freePort() {
    try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
      return s.getLocalPort();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(s3Driver(false));
    o.put("AWS_S3_ENDPOINT", WIRE::baseUrl);
    o.put("AWS_S3_BUCKET", () -> T1Data.BUCKET);
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T1Data.accessWorld();
    attachmentId = 9901;
    T1Data.attachment(attachmentId, 9501, "gros.bin", T1Data.key("gros.bin"), 1_000_000);
  }

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @BeforeEach
  void reset() {
    WIRE.resetAll();
  }

  private Response fetch() {
    return getAs(T1Data.ALICE, content(attachmentId));
  }

  private static void assertInternalError(Response r, CapturedOutput output) {
    assertThat(r.status()).isEqualTo(500);
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.text()).isEqualTo(ERROR_BODY);
    assertThat(r.text()).doesNotContain("S3").doesNotContain("amazon").doesNotContain("wiremock");
    assertThat(output.getAll()).doesNotContain("Exception in thread");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — stockage S3 : 403 : 500 JSON « Erreur interne du serveur. » sans détail")
  void forbidden(CapturedOutput output) {
    WIRE.stubFor(any(urlPathMatching(OBJECTS)).willReturn(aResponse().withStatus(403)));
    assertInternalError(fetch(), output);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — stockage S3 : 503, sans nouvelle tentative (lecture GET, m2) : 500 JSON")
  void unavailable(CapturedOutput output) {
    WIRE.stubFor(any(urlPathMatching(OBJECTS)).willReturn(aResponse().withStatus(503)));
    assertInternalError(fetch(), output);
  }

  @Test
  @DisplayName("SC-ATTACH-041 — stockage S3 : 500 : 500 JSON")
  void serverError(CapturedOutput output) {
    WIRE.stubFor(any(urlPathMatching(OBJECTS)).willReturn(aResponse().withStatus(500)));
    assertInternalError(fetch(), output);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — objet absent (NoSuchKey, 404) : 404 « Ressource introuvable. » et non 500 (DV-11)")
  void noSuchKey() {
    WIRE.stubFor(
        any(urlPathMatching(OBJECTS))
            .willReturn(
                aResponse()
                    .withStatus(404)
                    .withHeader("Content-Type", "application/xml")
                    .withBody("<Error><Code>NoSuchKey</Code><Message>x</Message></Error>")));
    Response r = fetch();
    assertThat(r.status()).isEqualTo(404);
    assertThat(r.text()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — réponse vide fermée par le serveur (connexion réinitialisée) avant les en-têtes : 500 JSON")
  void connectionReset(CapturedOutput output) {
    WIRE.stubFor(
        any(urlPathMatching(OBJECTS))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    assertInternalError(fetch(), output);
  }

  @Test
  @Timeout(600)
  @DisplayName(
      "SC-ATTACH-041 — délai du stockage supérieur au délai de lecture (60 s) : 500 JSON (délais non"
          + " configurables : test lent)")
  void slowStorage(CapturedOutput output) {
    WIRE.stubFor(
        any(urlPathMatching(OBJECTS))
            .willReturn(aResponse().withStatus(200).withFixedDelay(75_000)));
    assertInternalError(fetch(), output);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-040 — DV-13 : coupure du stockage après les en-têtes : 200 annoncé puis connexion"
          + " interrompue (corps incomplet), jamais un 500 tardif")
  void cutAfterHeaders(CapturedOutput output) {
    WIRE.stubFor(
        any(urlPathMatching(OBJECTS))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Length", "1000000")
                    .withBody("x".repeat(100))
                    .withFault(Fault.MALFORMED_RESPONSE_CHUNK)));
    Response r = fetch();
    if (r.status() == 200) {
      assertThat(r.complete()).isFalse();
      assertThat(r.text()).doesNotContain("Erreur interne du serveur");
    } else {
      // Panne vue avant le premier octet envoyé : 500 JSON admis par le contrat.
      assertThat(r.status()).isEqualTo(500);
      assertThat(r.text()).isEqualTo(ERROR_BODY);
    }
    assertThat(output.getAll()).doesNotContain("Exception in thread");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-041 — émulateur arrêté : /content répond 500 JSON, le service reste sain"
          + " (/actuator/health UP, le stockage n'est pas sondé par la santé)")
  void healthStaysGreenWhenStorageStopped(CapturedOutput output) {
    WIRE.stop();
    try {
      assertInternalError(fetch(), output);
      Response health = RawHttp.send(managementPort, "GET", "/actuator/health");
      assertThat(health.status()).isEqualTo(200);
      assertThat(health.text()).contains("\"status\":\"UP\"");
    } finally {
      WIRE.start();
    }
  }
}
