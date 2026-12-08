package com.taskora.board.adapter.out.symfony;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.board.application.port.out.StorageInspectionFailedException;
import com.taskora.board.domain.model.StoredObject;
import com.taskora.board.support.OpenApiContracts;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-COMMENT-023 (côté client) — {@link SymfonyStorageInspectionClient} contre Symfony simulé
 * (WireMock) : {@code POST /internal/storage/inspect}, en-tête {@code X-Internal-Secret}, corps
 * conforme à {@code symfony.internal.yaml#inspectStorageObjects} ; réponse lue strictement (une
 * entrée par clé demandée, {@code null} ou {@code {type, size}}, entrée non demandée ignorée) ;
 * délai de réponse de 3 s ; tout échec (statut ≠ 200, corps non conforme, délai, réseau) → {@link
 * StorageInspectionFailedException}, jamais une table partielle.
 */
class SymfonyStorageInspectionClientIT {
  private static final String PATH = "/internal/storage/inspect";
  private static final String SECRET = "test-board-to-symfony-inspection-0123456789";
  private static final String A = "2026/12/0123456789abcdef0123456789abcdef.png";
  private static final String B = "2026/12/fedcba9876543210fedcba9876543210/rapport.pdf";
  private static final JsonMapper JSON = JsonMapper.builder().build();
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

  private static SymfonyStorageInspectionClient client() {
    return new SymfonyStorageInspectionClient(server.baseUrl(), SECRET);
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

  // ------------------------------------------------------------------ nominal

  @Test
  @DisplayName(
      "SC-COMMENT-023 — requête : POST /internal/storage/inspect, X-Internal-Secret, JSON {keys} dans l'ordre, conforme au contrat ; réponse : objet ou absent, entrée non demandée ignorée")
  void nominal() {
    String body =
        "{\"objects\":{\""
            + A
            + "\":{\"type\":\"image/png\",\"size\":48213},\""
            + B
            + "\":null,\"2026/12/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png\":{\"type\":\"x\",\"size\":1}}}";
    answer(200, body, 0);

    Map<String, Optional<StoredObject>> out = client().inspect(List.of(A, B));

    assertThat(out).containsOnlyKeys(A, B);
    assertThat(out.get(A)).contains(new StoredObject("image/png", 48213));
    assertThat(out.get(B)).isEmpty();

    List<LoggedRequest> calls = calls();
    assertThat(calls).hasSize(1);
    LoggedRequest r = calls.getFirst();
    assertThat(r.getHeader("X-Internal-Secret")).isEqualTo(SECRET);
    assertThat(r.getHeader("Content-Type")).startsWith("application/json");
    assertThat(r.containsHeader("Authorization")).as("aucun jeton d'utilisateur").isFalse();
    JsonNode sent = JSON.readTree(r.getBodyAsString());
    List<String> keys = new ArrayList<>();
    sent.get("keys").forEach(k -> keys.add(k.asString()));
    assertThat(keys).containsExactly(A, B);

    ValidationReport report =
        contract.validate(
            SimpleRequest.Builder.post(PATH)
                .withContentType("application/json")
                .withHeader("X-Internal-Secret", SECRET)
                .withBody(r.getBodyAsString())
                .build(),
            SimpleResponse.Builder.ok().withContentType("application/json").withBody(body).build());
    assertThat(report.getMessages()).as("requête conforme au contrat").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-COMMENT-023 — type et taille rendus tels quels (aucune troncature côté client), taille au-delà de INT lue sans erreur")
  void valuesUntouched() {
    String longType = "application/" + "x".repeat(200);
    answer(
        200,
        "{\"objects\":{\""
            + A
            + "\":{\"type\":\""
            + longType
            + "\",\"size\":3000000000},\""
            + B
            + "\":{\"type\":\"\",\"size\":0}}}",
        0);
    Map<String, Optional<StoredObject>> out = client().inspect(List.of(A, B));
    assertThat(out.get(A)).contains(new StoredObject(longType, 3_000_000_000L));
    assertThat(out.get(B)).contains(new StoredObject("", 0));
  }

  @Test
  @DisplayName("SC-COMMENT-023 — liste de clés vide : aucun appel, table vide")
  void emptyListNoCall() {
    assertThat(client().inspect(List.of())).isEmpty();
    assertThat(calls()).isEmpty();
  }

  @Test
  @DisplayName("SC-COMMENT-023 — 50 clés : un seul appel, 50 clés dans le corps")
  void fiftyKeysOneCall() {
    StringBuilder objects = new StringBuilder("{\"objects\":{");
    List<String> keys = new ArrayList<>();
    for (int i = 0; i < 50; i++) {
      String k = "2026/12/" + String.format("%032x", i) + ".png";
      keys.add(k);
      objects.append(i == 0 ? "" : ",").append('"').append(k).append("\":null");
    }
    answer(200, objects.append("}}").toString(), 0);
    assertThat(client().inspect(keys)).hasSize(50);
    assertThat(calls()).hasSize(1);
    assertThat(JSON.readTree(calls().getFirst().getBodyAsString()).get("keys")).hasSize(50);
  }

  // ------------------------------------------------------------------ délais

  @Test
  @DisplayName(
      "SC-COMMENT-023 — réponse après 3,5 s : échec (délai de réponse de 3 s), en moins de 5 s")
  void readTimeout() {
    answer(200, "{\"objects\":{\"" + A + "\":null}}", 3_500);
    long start = System.nanoTime();
    Throwable t = catchThrowable(() -> client().inspect(List.of(A)));
    Duration took = Duration.ofNanos(System.nanoTime() - start);
    assertThat(t).isInstanceOf(StorageInspectionFailedException.class);
    assertThat(took)
        .isGreaterThanOrEqualTo(Duration.ofMillis(2_500))
        .isLessThan(Duration.ofSeconds(5));
  }

  @Test
  @DisplayName("SC-COMMENT-023 — réponse en 2,5 s : acceptée (sous le délai de 3 s)")
  void underTimeout() {
    answer(200, "{\"objects\":{\"" + A + "\":null}}", 2_500);
    assertThat(client().inspect(List.of(A)).get(A)).isEmpty();
  }

  @Test
  @DisplayName("SC-COMMENT-023 — Symfony injoignable (port fermé) : échec en moins de 2 s")
  void connectionRefused() throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort();
    }
    long start = System.nanoTime();
    Throwable t =
        catchThrowable(() ->
            new SymfonyStorageInspectionClient("http://127.0.0.1:" + port, SECRET)
                .inspect(List.of(A)));
    assertThat(t).isInstanceOf(StorageInspectionFailedException.class);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
  }

  @Test
  @DisplayName(
      "SC-COMMENT-023 — délais injectés : le constructeur à délais respecte le délai de réponse donné")
  void injectedTimeouts() {
    answer(200, "{\"objects\":{\"" + A + "\":null}}", 1_500);
    SymfonyStorageInspectionClient fast =
        new SymfonyStorageInspectionClient(
            server.baseUrl(), SECRET, Duration.ofMillis(500), Duration.ofMillis(500));
    assertThat(catchThrowable(() -> fast.inspect(List.of(A))))
        .isInstanceOf(StorageInspectionFailedException.class);
  }

  // ------------------------------------------------------------------ non conforme

  static Stream<Arguments> invalidAnswers() {
    return Stream.of(
        Arguments.of("500", 500, "{\"error\":\"Erreur interne du serveur.\"}"),
        Arguments.of("401", 401, "{\"error\":\"Accès interne refusé.\"}"),
        Arguments.of("400", 400, "{\"error\":\"Le champ \\\"keys\\\" est invalide.\"}"),
        Arguments.of("204", 204, ""),
        Arguments.of("201", 201, "{\"objects\":{\"" + A + "\":null}}"),
        Arguments.of("302", 302, ""),
        Arguments.of("non JSON", 200, "<html></html>"),
        Arguments.of("JSON tronqué", 200, "{\"objects\":{"),
        Arguments.of("tableau racine", 200, "[]"),
        Arguments.of("objects absent", 200, "{}"),
        Arguments.of("objects null", 200, "{\"objects\":null}"),
        Arguments.of("objects liste", 200, "{\"objects\":[null]}"),
        Arguments.of("entrée manquante", 200, "{\"objects\":{}}"),
        Arguments.of("type absent", 200, "{\"objects\":{\"" + A + "\":{\"size\":1}}}"),
        Arguments.of("type nombre", 200, "{\"objects\":{\"" + A + "\":{\"type\":1,\"size\":1}}}"),
        Arguments.of("type null", 200, "{\"objects\":{\"" + A + "\":{\"type\":null,\"size\":1}}}"),
        Arguments.of("taille absente", 200, "{\"objects\":{\"" + A + "\":{\"type\":\"x\"}}}"),
        Arguments.of(
            "taille négative", 200, "{\"objects\":{\"" + A + "\":{\"type\":\"x\",\"size\":-1}}}"),
        Arguments.of(
            "taille décimale", 200, "{\"objects\":{\"" + A + "\":{\"type\":\"x\",\"size\":1.5}}}"),
        Arguments.of(
            "taille chaîne", 200, "{\"objects\":{\"" + A + "\":{\"type\":\"x\",\"size\":\"1\"}}}"),
        Arguments.of(
            "taille null", 200, "{\"objects\":{\"" + A + "\":{\"type\":\"x\",\"size\":null}}}"),
        Arguments.of("entrée chaîne", 200, "{\"objects\":{\"" + A + "\":\"x\"}}"),
        Arguments.of("entrée nombre", 200, "{\"objects\":{\"" + A + "\":0}}"),
        Arguments.of("entrée liste", 200, "{\"objects\":{\"" + A + "\":[]}}"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidAnswers")
  @DisplayName(
      "SC-COMMENT-023 — réponse non conforme (statut ≠ 200, corps invalide, entrée manquante ou mal formée) → StorageInspectionFailedException, sans clé dans le message")
  void invalidAnswer(String label, int status, String body) {
    answer(status, body, 0);
    Throwable t = catchThrowable(() -> client().inspect(List.of(A)));
    assertThat(t).as(label).isInstanceOf(StorageInspectionFailedException.class);
    assertThat(String.valueOf(t.getMessage())).as("aucune clé dans le message").doesNotContain(A);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("faults")
  @DisplayName("SC-COMMENT-023 — panne réseau → StorageInspectionFailedException")
  void networkFault(Fault fault) {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withFault(fault)));
    assertThat(catchThrowable(() -> client().inspect(List.of(A))))
        .isInstanceOf(StorageInspectionFailedException.class);
  }

  static Stream<Fault> faults() {
    return Stream.of(
        Fault.CONNECTION_RESET_BY_PEER,
        Fault.EMPTY_RESPONSE,
        Fault.MALFORMED_RESPONSE_CHUNK,
        Fault.RANDOM_DATA_THEN_CLOSE);
  }

  @Test
  @DisplayName(
      "SC-COMMENT-023 — clé numérique : objects reste un objet ({\"0\":null}) et est lu comme tel")
  void numericLookingKey() {
    answer(200, "{\"objects\":{\"0\":null}}", 0);
    assertThat(client().inspect(List.of("0")).get("0")).isEmpty();
  }
}
