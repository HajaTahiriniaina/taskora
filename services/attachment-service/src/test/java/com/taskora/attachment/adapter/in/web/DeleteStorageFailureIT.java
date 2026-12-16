package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2WebTestBase;
import java.util.LinkedHashMap;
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
 * SC-ATTACH-013 (D-ATT-12 = a) — panne du stockage à la suppression des objets : la ligne est déjà
 * supprimée et validée, la réponse reste 204, le journal porte un {@code WARN} avec le nombre de
 * clés seulement (ni clé, ni nom).
 */
@ExtendWith(OutputCaptureExtension.class)
class DeleteStorageFailureIT extends T2WebTestBase {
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

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-013 — stockage en panne à la suppression des objets : 204, ligne supprimée, activité écrite,"
          + " WARN sans clé ni nom dans le journal")
  void deleteStillSucceeds(CapturedOutput output) {
    WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(500)));
    String name = "Dossier-Confidentiel-Martin.pdf";
    String key = T1Data.key("o9990.pdf");
    T2Data.attachmentBy(9990, T2Data.CARD, name, key, T2Data.ALICE, T1Data.key("thumb.webp"), null);
    long acts = T2Data.activityCount();
    Resp r = deleteAs(T2Data.ALICE, 9990);
    assertThat(r.status()).isEqualTo(204);
    assertThat(r.body()).isEmpty();
    assertThat(T2Data.row(9990)).isNull();
    assertThat(T2Data.activityCount()).isEqualTo(acts + 1);
    assertThat(output.getAll())
        .contains("WARN")
        .doesNotContain(name)
        .doesNotContain("Dossier-Confidentiel")
        .doesNotContain(key)
        .doesNotContain("thumb.webp")
        .doesNotContain("\n\tat ");
  }
}
