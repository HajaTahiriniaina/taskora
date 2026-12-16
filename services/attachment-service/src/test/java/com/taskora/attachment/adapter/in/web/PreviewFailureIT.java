package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-055 — échecs de conversion à travers le service complet et le vrai adaptateur,
 * Gotenberg simulé par WireMock, délais et borne réduits par {@code attachment.preview.*}.
 */
class PreviewFailureIT extends T3WebTestBase {
  private static final WireMockServer WIRE =
      new WireMockServer(WireMockConfiguration.options().port(freePort()).bindAddress("127.0.0.1"));
  private static final byte[] PDF =
      "%PDF-1.7\nrendu de test\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] DOCX = T3Data.corpus("document.docx");

  static {
    WIRE.start();
  }

  private static int freePort() {
    try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
      return s.getLocalPort();
    } catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("GOTENBERG_URL", WIRE::baseUrl);
    o.put("attachment.preview.connect-timeout", () -> "1s");
    o.put("attachment.preview.timeout", () -> "2s");
    o.put("attachment.preview.max-pdf-bytes", () -> "4096");
    o.put("attachment.preview.wait", () -> "2s");
    configure(r, o);
  }

  @BeforeAll
  static void world() {
    T2Data.world();
  }

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @BeforeEach
  void healthyGotenberg() {
    if (!WIRE.isRunning()) {
      WIRE.start();
    }
    restore();
  }

  private static void restore() {
    WIRE.resetAll();
    WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200).withBody(PDF)));
  }

  private static void answer(ResponseDefinitionBuilder response) {
    WIRE.resetAll();
    WIRE.stubFor(any(anyUrl()).willReturn(response));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private Doc fresh() {
    return T3Data.doc(storage().store(), "panne.docx", DOCX);
  }

  private void assertFailsWithoutSideEffect(Doc doc) {
    Set<String> keys = storage().keys();
    Set<String> tmp = T3Data.temporaryFiles();
    Resp r = preview(T2Data.ALICE, doc.id());
    assertJsonError(r, 502, T3Data.CONVERSION_FAILED);
    assertThat(T3Data.previewKey(doc.id())).isNull();
    assertThat(storage().keys()).isEqualTo(keys);
    assertThat(T3Data.temporaryFiles()).isEqualTo(tmp);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-008 Gotenberg en panne : 502 au message D-ATT-8 = b (DV-23), preview_key nulle, aucun objet")
  void gotenbergDown() {
    answer(aResponse().withStatus(500));
    assertFailsWithoutSideEffect(fresh());
  }

  @Test
  @DisplayName("SC-ATTACH-008 Gotenberg hors délai : 502 au message D-ATT-8 = b, aucun objet")
  void gotenbergTimeout() {
    answer(aResponse().withStatus(200).withBody(PDF).withFixedDelay(8000));
    assertFailsWithoutSideEffect(fresh());
  }

  static Stream<Named<ResponseDefinitionBuilder>> failures() {
    return Stream.of(
        Named.of("statut 400", aResponse().withStatus(400).withBody("refus")),
        Named.of("statut 500", aResponse().withStatus(500).withBody("erreur")),
        Named.of("statut 503", aResponse().withStatus(503)),
        Named.of("réponse après le délai", aResponse().withBody(PDF).withFixedDelay(8000)),
        Named.of(
            "réponse qui ne se termine pas",
            aResponse().withBody(new byte[2000]).withChunkedDribbleDelay(20, 30000)),
        Named.of("connexion réinitialisée", aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)),
        Named.of("corps tronqué", aResponse().withFault(Fault.MALFORMED_RESPONSE_CHUNK)),
        Named.of("réponse vide de tout octet HTTP", aResponse().withFault(Fault.EMPTY_RESPONSE)),
        Named.of("PDF au-delà de la borne", aResponse().withBody(new byte[4097])));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("failures")
  @DisplayName(
      "SC-ATTACH-055 échec de conversion : 502 exact, preview_key inchangée, aucun objet, aucun fichier temporaire, puis succès une fois Gotenberg rétabli")
  void failureThenRecovery(ResponseDefinitionBuilder response) {
    Doc doc = fresh();
    answer(response);
    assertFailsWithoutSideEffect(doc);
    restore();
    String key = assertConverted(preview(T2Data.ALICE, doc.id()), doc);
    assertThat(storage().read(key)).isEqualTo(PDF);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 Gotenberg refuse la connexion : 502 exact sans effet, puis succès après redémarrage")
  void connectionRefused() {
    Doc doc = fresh();
    WIRE.stop();
    try {
      assertFailsWithoutSideEffect(doc);
    } finally {
      WIRE.start();
    }
    restore();
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
  }

  @Test
  @DisplayName("SC-ATTACH-055 preview_key '0' avant l'échec : valeur inchangée après le 502")
  void previewKeyUnchanged() {
    Doc doc = T3Data.doc(storage().store(), T2Data.CARD, "z.docx", "z.docx", "0", DOCX);
    answer(aResponse().withStatus(500));
    assertJsonError(preview(T2Data.ALICE, doc.id()), 502, T3Data.CONVERSION_FAILED);
    assertThat(T3Data.previewKey(doc.id())).isEqualTo("0");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 la place de conversion est rendue : six échecs de suite répondent 502 (jamais 503) avec 2 places")
  void slotIsReleased() {
    answer(aResponse().withStatus(500));
    for (int i = 0; i < 6; i++) {
      assertFailsWithoutSideEffect(fresh());
    }
    restore();
    Doc doc = fresh();
    assertConverted(preview(T2Data.ALICE, doc.id()), doc);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-055 service sain : /actuator/health UP pendant et après la panne, Gotenberg hors santé")
  void healthStaysUp() {
    Doc doc = fresh();
    WIRE.stop();
    try {
      assertFailsWithoutSideEffect(doc);
      RawHttp.Response during = RawHttp.send(managementPort, "GET", "/actuator/health");
      assertThat(during.status()).isEqualTo(200);
      assertThat(during.text()).contains("\"status\":\"UP\"");
    } finally {
      WIRE.start();
    }
    restore();
    RawHttp.Response after = RawHttp.send(managementPort, "GET", "/actuator/health");
    assertThat(after.status()).isEqualTo(200);
    assertThat(after.text()).contains("\"status\":\"UP\"");
  }
}
