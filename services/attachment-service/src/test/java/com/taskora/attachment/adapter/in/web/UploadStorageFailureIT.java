package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-016 (stockage indisponible à l'écriture de l'original : 500, aucune ligne, aucune
 * activité, aucune miniature tentée, journal sans clé ni nom) et SC-ATTACH-005 (panne du stockage à
 * l'écriture de la miniature : 201, {@code thumbUrl} nul), avec un S3 simulé par WireMock.
 */
@ExtendWith(OutputCaptureExtension.class)
class UploadStorageFailureIT extends T2WebTestBase {
  private static final String OBJECTS = "/" + T1Data.BUCKET + "/pfx/.*";
  private static final String SECRET_NAME = "Dossier-Secret-Client-9d3f.pdf";
  private static final WireMockServer WIRE =
      new WireMockServer(WireMockConfiguration.options().port(freePort()).bindAddress("127.0.0.1"));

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
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(s3Driver(false));
    o.put("AWS_S3_ENDPOINT", WIRE::baseUrl);
    o.put("AWS_S3_BUCKET", () -> T1Data.BUCKET);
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
  void reset() {
    WIRE.resetAll();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  private void assertNothingRecorded(long rows, long acts, int outbox) {
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
    assertThat(T2Data.outbox()).hasSize(outbox);
  }

  @ParameterizedTest(name = "statut {0}")
  @ValueSource(ints = {403, 500, 503})
  @DisplayName(
      "SC-ATTACH-016 — écriture de l'original en échec : 500 « Erreur interne du serveur. » sans détail,"
          + " aucune ligne, aucune activité, aucun événement, aucune miniature tentée, journal sans nom ni clé")
  void originalWriteFails(int status, CapturedOutput output) {
    WIRE.stubFor(any(urlPathMatching(OBJECTS)).willReturn(aResponse().withStatus(status)));
    long rows = T2Data.attachmentCount();
    long acts = T2Data.activityCount();
    int outbox = T2Data.outbox().size();
    Resp r =
        postFile(T2Data.ALICE, T2Data.CARD, SECRET_NAME, "image/png", T2Images.noisePng(1000, 800));
    assertJsonError(r, 500, INTERNAL);
    assertThat(r.text()).doesNotContain("S3").doesNotContain("amazon").doesNotContain("wiremock");
    assertNothingRecorded(rows, acts, outbox);
    assertThat(WIRE.getAllServeEvents())
        .as("aucune miniature tentée")
        .noneMatch(e -> e.getRequest().getUrl().contains("thumb.webp"));
    assertThat(output.getAll())
        .doesNotContain(SECRET_NAME)
        .doesNotContain("Dossier-Secret")
        .doesNotContain("/pfx/")
        .doesNotContain("\n\tat ")
        .doesNotContain("Caused by:");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-016 — connexion réinitialisée pendant l'écriture de l'original : 500 JSON, aucune ligne")
  void connectionReset() {
    WIRE.stubFor(
        any(urlPathMatching(OBJECTS))
            .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
    long rows = T2Data.attachmentCount();
    long acts = T2Data.activityCount();
    Resp r =
        postFile(T2Data.ALICE, T2Data.CARD, "x.pdf", "application/pdf", ascii("%PDF-1.4\n%%EOF\n"));
    assertJsonError(r, 500, INTERNAL);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
    assertThat(T2Data.activityCount()).isEqualTo(acts);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-016 — POST /api/uploads : même panne, même 500 JSON, aucune ligne ni activité")
  void richTextUploadFails() {
    WIRE.stubFor(any(urlPathMatching(OBJECTS)).willReturn(aResponse().withStatus(500)));
    long rows = T2Data.attachmentCount();
    Resp r = postUpload(T2Data.ALICE, "x.pdf", "application/pdf", ascii("%PDF-1.4\n%%EOF\n"));
    assertJsonError(r, 500, INTERNAL);
    assertThat(T2Data.attachmentCount()).isEqualTo(rows);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-005 — panne du stockage à l'écriture de la miniature seulement : 201, thumbUrl nul,"
          + " thumb_key NULL, l'original est enregistré")
  void thumbnailWriteFails(CapturedOutput output) {
    WIRE.stubFor(
        put(urlPathMatching(OBJECTS))
            .atPriority(5)
            .willReturn(aResponse().withStatus(200).withHeader("ETag", "\"abc\"")));
    WIRE.stubFor(
        put(urlPathMatching("/" + T1Data.BUCKET + "/pfx/.*thumb\\.webp"))
            .atPriority(1)
            .willReturn(aResponse().withStatus(500)));
    Resp r =
        postFile(
            T2Data.ALICE,
            T2Data.CARD,
            SECRET_NAME.replace(".pdf", ".png"),
            "image/png",
            T2Images.noisePng(1000, 800));
    assertThat(r.status()).as(r.text()).isEqualTo(201);
    assertThat(r.json().get("thumbUrl").isNull()).isTrue();
    assertThat(r.json().get("image").asBoolean()).isTrue();
    assertThat(T2Data.row(r.json().get("id").asLong()).get("thumb_key")).isNull();
    assertThat(output.getAll()).doesNotContain("Dossier-Secret").doesNotContain("thumb.webp");
  }
}
