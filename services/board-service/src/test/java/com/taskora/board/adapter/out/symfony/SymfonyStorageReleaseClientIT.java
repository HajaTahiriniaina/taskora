package com.taskora.board.adapter.out.symfony;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.out.DeliveryOutcome;
import com.taskora.board.support.OpenApiContracts;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-TRASH-017 (côté client) — {@link SymfonyStorageReleaseClient} contre Symfony simulé (WireMock)
 * : {@code POST /internal/storage/release}, {@code X-Internal-Secret}, charge envoyée telle quelle,
 * conforme à {@code symfony.internal.yaml#releaseStorageKeys} ; 200 conforme → livré ; 400, 401,
 * 409 → échec définitif ; 404, 5xx, délai, panne réseau, 200 non conforme → rejouable ; connexion 1
 * s, réponse 20 s (B-ADR-17 point 7). Jamais d'exception, jamais de clé dans un message.
 */
class SymfonyStorageReleaseClientIT {
  private static final String PATH = "/internal/storage/release";
  private static final String SECRET = "test-board-to-symfony-release-0123456789";
  private static final String EVENT = "6f1d2c3b-4a59-4e7f-8d6c-5b4a39281706";
  private static final String KEY = "2026/12/0123456789abcdef0123456789abcdef.png";
  private static final String PAYLOAD =
      "{\"eventId\":\"" + EVENT + "\",\"keys\":[\"" + KEY + "\"]}";
  private static WireMockServer server;
  private static OpenApiInteractionValidator contract;

  @BeforeAll
  static void start() {
    server = new WireMockServer(wireMockConfig().dynamicPort());
    server.start();
    contract =
        OpenApiInteractionValidator.createForSpecificationUrl(
                OpenApiContracts.SYMFONY_INTERNAL.toUri().toString())
            .withBasePathOverride("/")
            .build();
  }

  @AfterAll
  static void stop() {
    server.stop();
  }

  @BeforeEach
  void reset() {
    server.resetAll();
  }

  private static SymfonyStorageReleaseClient client() {
    return new SymfonyStorageReleaseClient(server.baseUrl(), SECRET);
  }

  private static void answer(int status, String body, int delayMillis) {
    server.stubFor(
        post(urlEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)
                    .withFixedDelay(delayMillis)));
  }

  private static List<LoggedRequest> calls() {
    return server.findAll(postRequestedFor(urlEqualTo(PATH)));
  }

  @Test
  @DisplayName(
      "SC-TRASH-017 — requête : POST /internal/storage/release, X-Internal-Secret, charge telle quelle, conforme au contrat ; 200 conforme → DELIVERED")
  void nominal() {
    String body = "{\"released\":1,\"skipped\":0}";
    answer(200, body, 0);
    assertThat(client().release(PAYLOAD)).isEqualTo(DeliveryOutcome.DELIVERED);
    List<LoggedRequest> calls = calls();
    assertThat(calls).hasSize(1);
    LoggedRequest r = calls.getFirst();
    assertThat(r.getHeader("X-Internal-Secret")).isEqualTo(SECRET);
    assertThat(r.getHeader("Content-Type")).startsWith("application/json");
    assertThat(r.containsHeader("Authorization")).as("aucun jeton d'utilisateur").isFalse();
    assertThat(r.getBodyAsString()).isEqualTo(PAYLOAD);
    ValidationReport report =
        contract.validate(
            SimpleRequest.Builder.post(PATH)
                .withContentType("application/json")
                .withHeader("X-Internal-Secret", SECRET)
                .withBody(r.getBodyAsString())
                .build(),
            SimpleResponse.Builder.ok().withContentType("application/json").withBody(body).build());
    assertThat(report.getMessages()).as("requête et réponse conformes au contrat").isEmpty();
  }

  @Test
  @DisplayName("SC-TRASH-017 — rejeu reconnu par Symfony ({released: 0, skipped: 0}) : DELIVERED")
  void replayIsDelivered() {
    answer(200, "{\"released\":0,\"skipped\":0}", 0);
    assertThat(client().release(PAYLOAD)).isEqualTo(DeliveryOutcome.DELIVERED);
  }

  static Stream<Arguments> outcomes() {
    String err = "{\"error\":\"x\"}";
    return Stream.of(
        Arguments.of("400", 400, err, DeliveryOutcome.PERMANENT_FAILURE),
        Arguments.of("401", 401, err, DeliveryOutcome.PERMANENT_FAILURE),
        Arguments.of("409", 409, err, DeliveryOutcome.PERMANENT_FAILURE),
        Arguments.of("404", 404, err, DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of(
            "500",
            500,
            "{\"error\":\"Erreur interne du serveur.\"}",
            DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("502", 502, "", DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("503", 503, err, DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("504", 504, "", DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("200 non JSON", 200, "<html></html>", DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("200 vide", 200, "", DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of(
            "200 sans released", 200, "{\"skipped\":0}", DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of(
            "200 released chaîne",
            200,
            "{\"released\":\"1\",\"skipped\":0}",
            DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of(
            "200 released négatif",
            200,
            "{\"released\":-1,\"skipped\":0}",
            DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("200 tableau", 200, "[]", DeliveryOutcome.RETRYABLE_FAILURE),
        Arguments.of("200 JSON tronqué", 200, "{\"released\":", DeliveryOutcome.RETRYABLE_FAILURE));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("outcomes")
  @DisplayName(
      "SC-TRASH-017 — classement des réponses : 400, 401, 409 définitifs ; 404, 5xx et 200 non conforme rejouables")
  void classification(String label, int status, String body, DeliveryOutcome expected) {
    answer(status, body, 0);
    assertThat(client().release(PAYLOAD)).as(label).isEqualTo(expected);
  }

  static Stream<Fault> faults() {
    return Stream.of(
        Fault.CONNECTION_RESET_BY_PEER,
        Fault.EMPTY_RESPONSE,
        Fault.MALFORMED_RESPONSE_CHUNK,
        Fault.RANDOM_DATA_THEN_CLOSE);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("faults")
  @DisplayName("SC-TRASH-017 — panne réseau : rejouable, sans exception")
  void networkFault(Fault fault) {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withFault(fault)));
    assertThat(client().release(PAYLOAD)).isEqualTo(DeliveryOutcome.RETRYABLE_FAILURE);
  }

  @Test
  @DisplayName(
      "SC-TRASH-017 — Symfony injoignable (port fermé) : rejouable en moins de 2 s (connexion 1 s)")
  void connectionRefused() throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    long start = System.nanoTime();
    DeliveryOutcome out =
        new SymfonyStorageReleaseClient("http://127.0.0.1:" + port, SECRET).release(PAYLOAD);
    assertThat(out).isEqualTo(DeliveryOutcome.RETRYABLE_FAILURE);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
  }

  @Test
  @DisplayName(
      "SC-TRASH-017 — délais injectés : une réponse plus lente que le délai de réponse donné est rejouable")
  void injectedReadTimeout() {
    answer(200, "{\"released\":1,\"skipped\":0}", 1_500);
    SymfonyStorageReleaseClient fast =
        new SymfonyStorageReleaseClient(
            server.baseUrl(), SECRET, Duration.ofMillis(500), Duration.ofMillis(500));
    assertThat(fast.release(PAYLOAD)).isEqualTo(DeliveryOutcome.RETRYABLE_FAILURE);
  }

  @Test
  @DisplayName(
      "SC-TRASH-017 — délai de réponse par défaut de 20 s : une réponse en 2,5 s (longue suppression) est acceptée")
  void defaultReadTimeoutIsLong() {
    answer(200, "{\"released\":1,\"skipped\":0}", 2_500);
    assertThat(client().release(PAYLOAD)).isEqualTo(DeliveryOutcome.DELIVERED);
  }
}
