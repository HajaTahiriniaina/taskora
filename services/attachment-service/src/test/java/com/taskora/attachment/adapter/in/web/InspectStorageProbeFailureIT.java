package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.http.Fault;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-061 — inspection dont la sonde du compartiment échoue après un {@code HEAD} 404. */
@ExtendWith(OutputCaptureExtension.class)
class InspectStorageProbeFailureIT extends T4WebTestBase {
  private static final WireMockServer WIRE =
      new WireMockServer(WireMockConfiguration.options().dynamicPort().bindAddress("127.0.0.1"));

  static {
    WIRE.start();
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    Map<String, Supplier<Object>> o = new LinkedHashMap<>(localDriver());
    o.put("STORAGE_DRIVER", () -> "s3");
    o.put("AWS_S3_BUCKET", () -> T1Data.BUCKET);
    o.put("AWS_S3_REGION", () -> "eu-west-3");
    o.put("AWS_S3_ENDPOINT", WIRE::baseUrl);
    configure(r, o);
  }

  @BeforeEach
  void reset() {
    WIRE.resetAll();
    WIRE.stubFor(WireMock.head(anyUrl()).willReturn(aResponse().withStatus(404)));
  }

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private void assertInspectFails(ResponseDefinitionBuilder probe, CapturedOutput output) {
    WIRE.stubFor(WireMock.get(anyUrl()).willReturn(probe));
    String key = T1Data.key("secret-sonde.pdf");
    assertJsonError(inspect(List.of(key)), 500, INTERNAL);
    assertThat(output.getAll())
        .doesNotContain(key)
        .doesNotContain("secret-sonde")
        .doesNotContain(key.substring(8, 40));
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde en 403 → 500, jamais null ; aucune clé dans les journaux")
  void probeForbidden(CapturedOutput output) {
    assertInspectFails(aResponse().withStatus(403), output);
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde en 500 → 500, jamais null ; aucune clé dans les journaux")
  void probeServerError(CapturedOutput output) {
    assertInspectFails(aResponse().withStatus(500), output);
  }

  @Test
  @DisplayName("SC-ATTACH-061 sonde coupée → 500, jamais null ; aucune clé dans les journaux")
  void probeReset(CapturedOutput output) {
    assertInspectFails(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER), output);
  }
}
