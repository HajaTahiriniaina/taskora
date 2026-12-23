package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-061 — stockage S3 qui répond 403, 500 ou trop lentement (DV-31). */
class InspectStorageFailureIT extends T4WebTestBase {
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
  }

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static List<String> keys(int n) {
    return IntStream.range(0, n).mapToObj(i -> T1Data.key("f" + i + ".pdf")).toList();
  }

  @Test
  @DisplayName("SC-ATTACH-061 S3 404 → null ; 403 ou 500 → 500 pour toute la requête")
  void errorStatuses() {
    List<String> keys = keys(2);
    WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(404)));
    Resp absent = inspect(keys);
    assertThat(absent.status()).as("corps %s", absent.text()).isEqualTo(200);
    assertThat(absent.json().get("objects").get(keys.getFirst()).isNull()).isTrue();
    for (int status : new int[] {403, 500}) {
      WIRE.resetAll();
      WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(404)));
      WIRE.stubFor(
          any(urlPathMatching(".*/f1\\.pdf"))
              .atPriority(1)
              .willReturn(aResponse().withStatus(status)));
      assertJsonError(inspect(keys), 500, INTERNAL);
    }
  }

  @Test
  @DisplayName(
      "SC-ATTACH-061 stockage lent : 500 à l'échéance globale de 2,5 s, plus aucune clé interrogée au-delà")
  void globalDeadline() {
    WIRE.stubFor(any(anyUrl()).willReturn(aResponse().withStatus(404).withFixedDelay(1000)));
    long start = System.nanoTime();
    Resp r = inspect(keys(10));
    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
    assertJsonError(r, 500, INTERNAL);
    assertThat(elapsed).isBetween(Duration.ofMillis(2000), Duration.ofMillis(6000));
    assertThat(WIRE.findAll(anyRequestedFor(anyUrl()))).hasSizeBetween(2, 3);
  }
}
