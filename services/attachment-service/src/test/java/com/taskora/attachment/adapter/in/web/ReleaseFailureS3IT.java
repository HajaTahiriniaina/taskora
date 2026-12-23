package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T4WebTestBase;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-ATTACH-063 — lot S3 en erreur partielle (vrai adaptateur, réponse simulée). */
class ReleaseFailureS3IT extends T4WebTestBase {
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

  @AfterAll
  static void stop() {
    WIRE.stop();
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.local();
  }

  private static void deleteResult(String content) {
    WIRE.resetAll();
    WIRE.stubFor(
        any(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/xml")
                    .withBody("<DeleteResult>" + content + "</DeleteResult>")));
  }

  @Test
  @DisplayName("SC-ATTACH-063 erreur partielle d'un lot S3 : 500 sans reçu ; rejeu 200 et reçu")
  void partialError() {
    List<String> keys = List.of(T1Data.key("a.pdf"), T1Data.key("b.pdf"));
    String eventId = newEventId();
    deleteResult("<Error><Key>x</Key><Code>AccessDenied</Code><Message>refus</Message></Error>");
    assertJsonError(release(eventId, keys), 500, INTERNAL);
    assertThat(receipts(eventId)).isZero();
    deleteResult("");
    assertReleased(release(eventId, keys), 2, 0);
    assertThat(receipts(eventId)).isEqualTo(1);
    assertThat(WIRE.getAllServeEvents()).isNotEmpty();
  }
}
