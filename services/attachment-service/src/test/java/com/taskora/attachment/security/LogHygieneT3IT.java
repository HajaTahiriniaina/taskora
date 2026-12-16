package com.taskora.attachment.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.Jwt;
import com.taskora.attachment.support.RawHttp;
import com.taskora.attachment.support.Sentinels;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T3Data;
import com.taskora.attachment.support.T3Data.Doc;
import com.taskora.attachment.support.T3WebTestBase;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-028 (volet T3) — hygiène des journaux sur tous les chemins de {@code /preview} (succès,
 * aperçu connu, 405, 401, 404, 422, 502, original absent, mise à jour en échec), avec le stockage
 * S3 et le vrai adaptateur Gotenberg contre WireMock : ni nom, ni clé, ni URL de Gotenberg, ni
 * corps de Gotenberg, ni URL signée, en {@code INFO} comme en {@code WARN}.
 */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneT3IT extends T3WebTestBase {
  private static final String NAME = "Nom-Sentinelle-T3-" + Sentinels.hex(6);
  private static final String GOTENBERG_BODY = "corps-gotenberg-sentinelle-" + Sentinels.hex(6);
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
    o.put("GOTENBERG_URL", WIRE::baseUrl);
    o.put("attachment.preview.timeout", () -> "2s");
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

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  private Doc fresh(String extension) {
    return T3Data.doc(
        storage().store(),
        T2Data.CARD,
        NAME + extension,
        NAME + extension,
        null,
        T3Data.corpus("document.docx"));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 tous les chemins de /preview : aucun nom, clé, URL ou corps de Gotenberg, URL signée, jeton ni adresse en INFO ni en WARN")
  void nothingSensitiveInLogs(CapturedOutput output) {
    int offset = output.getAll().length();
    WIRE.stubFor(
        any(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(("%PDF-1.7 " + GOTENBERG_BODY).getBytes(StandardCharsets.US_ASCII))));
    Doc ok = fresh(".docx");
    String key = assertConverted(preview(T2Data.ALICE, ok.id()), ok);
    assertThat(preview(T2Data.ALICE, ok.id()).status()).isEqualTo(200);
    assertThat(preview(T2Data.EVE, ok.id()).status()).isEqualTo(404);
    String expired = Jwt.expired(T1Data.email(T2Data.ALICE));
    assertThat(T2Http.body(port, "GET", ok.preview(), expired, null, new byte[0]).status())
        .isEqualTo(401);
    assertThat(RawHttp.send(port, "PUT", ok.preview(), "Content-Length: 0").status())
        .isEqualTo(405);
    assertThat(preview(T2Data.ALICE, fresh(".zip").id()).status()).isEqualTo(422);

    Doc absent = T3Data.row(T2Data.CARD, NAME + "-absent.docx", T1Data.key(NAME + ".docx"), null);
    assertThat(preview(T2Data.ALICE, absent.id()).status()).isEqualTo(404);
    Doc outside = T3Data.row(T2Data.CARD, NAME + "-piege.docx", "legacy/" + NAME + ".docx", null);
    assertThat(preview(T2Data.ALICE, outside.id()).status()).isEqualTo(404);

    Doc failing = fresh(".docx");
    int beforeFailure = output.getAll().length();
    WIRE.resetAll();
    WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500).withBody(GOTENBERG_BODY)));
    assertThat(preview(T2Data.ALICE, failing.id()).status()).isEqualTo(502);
    assertThat(output.getAll().substring(beforeFailure))
        .as("échec de conversion journalisé (A-ATT-24 point 4)")
        .contains("operation=convert")
        .contains("durationMs=");
    WIRE.resetAll();
    WIRE.stubFor(
        any(anyUrl())
            .willReturn(aResponse().withStatus(200).withBody(GOTENBERG_BODY).withFixedDelay(8000)));
    assertThat(preview(T2Data.ALICE, failing.id()).status()).isEqualTo(502);

    WIRE.resetAll();
    WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(200).withBody(GOTENBERG_BODY)));
    AttachmentDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER att_t3_log_fail BEFORE UPDATE ON taskora.attachment FOR EACH ROW SIGNAL"
                + " SQLSTATE '45000' SET MESSAGE_TEXT = 'echec-sentinelle-journal-t3'"));
    try {
      assertThat(preview(T2Data.ALICE, failing.id()).status()).isEqualTo(500);
    } finally {
      AttachmentDatabase.rootExecute(List.of("DROP TRIGGER IF EXISTS taskora.att_t3_log_fail"));
    }

    String logs = output.getAll().substring(offset);
    assertThat(logs)
        .doesNotContain(NAME)
        .doesNotContain(key)
        .doesNotContain(key.substring(8, 40))
        .doesNotContain(ok.key())
        .doesNotContain(failing.key())
        .doesNotContain("apercu.pdf")
        .doesNotContain(WIRE.baseUrl())
        .doesNotContain("127.0.0.1:" + WIRE.port())
        .doesNotContain("/forms/libreoffice/convert")
        .doesNotContain(GOTENBERG_BODY)
        .doesNotContain("X-Amz-Signature")
        .doesNotContain("X-Amz-Credential")
        .doesNotContain(T2Data.token(T2Data.ALICE))
        .doesNotContain(expired)
        .doesNotContain(T1Data.email(T2Data.ALICE))
        .doesNotContain(T1Data.email(T2Data.EVE))
        .doesNotContain("echec-sentinelle-journal-t3")
        .doesNotContain("\n\tat ")
        .doesNotContain("Caused by:");
    for (String secret : Sentinels.secrets()) {
      assertThat(logs).as("sentinelle").doesNotContain(secret);
    }
  }
}
