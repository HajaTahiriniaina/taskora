package com.taskora.attachment.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.taskora.attachment.support.T1Data;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Http.Resp;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T2Storage;
import com.taskora.attachment.support.T2Tmp;
import com.taskora.attachment.support.T2WebTestBase;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-052 — fichiers temporaires supprimés après chaque requête : succès (image et miniature
 * comprises), refus d'accès, refus du corps, panne du stockage, coupure de la connexion. Les
 * fichiers du corps et des miniatures vivent dans {@code java.io.tmpdir} ; l'instantané de {@link
 * T2Tmp} doit être identique avant et après.
 */
class TempFileCleanupIT extends T2WebTestBase {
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
    o.put("ATTACHMENT_UPLOAD_CONCURRENCY", () -> "4");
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
  void stubStorage() {
    WIRE.resetAll();
    WIRE.stubFor(
        any(urlPathMatching("/" + T1Data.BUCKET + "/pfx/.*"))
            .willReturn(aResponse().withStatus(200).withHeader("ETag", "\"abc\"")));
  }

  @Override
  protected T2Storage storage() {
    return T2Storage.s3();
  }

  private void assertClean(Set<String> before) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(T2Tmp.snapshot()).isEqualTo(before));
  }

  @Test
  @DisplayName(
      "SC-ATTACH-052 — succès : fichier du corps et fichier de la miniature supprimés (image 1000 × 800), sur les deux routes")
  void afterSuccess() {
    Set<String> before = T2Tmp.snapshot();
    assertThat(
            postFile(T2Data.ALICE, T2Data.CARD, "ok.png", "image/png", T2Images.noisePng(1000, 800))
                .status())
        .isEqualTo(201);
    assertThat(postUpload(T2Data.ALICE, "ok.txt", "text/plain", ascii("texte")).status())
        .isEqualTo(201);
    assertClean(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-052 — refus d'accès (404), corps refusé (400) et panne du stockage (500) : aucun fichier temporaire ne reste")
  void afterRefusals() {
    Set<String> before = T2Tmp.snapshot();
    assertThat(postFile(T2Data.EVE, T2Data.CARD, "x.txt", "text/plain", ascii("x")).status())
        .isEqualTo(404);
    assertThat(
            com.taskora.attachment.support.T2Http.body(
                    port,
                    "POST",
                    attachmentsOf(T2Data.CARD),
                    T2Data.token(T2Data.ALICE),
                    "text/plain",
                    "x".getBytes())
                .status())
        .isEqualTo(400);
    WIRE.resetAll();
    WIRE.stubFor(
        any(urlPathMatching("/" + T1Data.BUCKET + "/pfx/.*"))
            .willReturn(aResponse().withStatus(500)));
    Resp failed =
        postFile(T2Data.ALICE, T2Data.CARD, "y.png", "image/png", T2Images.noisePng(1000, 800));
    assertJsonError(failed, 500, INTERNAL);
    assertClean(before);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-052 — connexion coupée pendant le corps : aucun fichier temporaire ne reste")
  void afterCut() throws IOException {
    Set<String> before = T2Tmp.snapshot();
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
      OutputStream out = s.getOutputStream();
      String head =
          "--b\r\nContent-Disposition: form-data; name=\"file\"; filename=\"c.bin\"\r\n"
              + "Content-Type: application/octet-stream\r\n\r\n";
      out.write(
          ("POST /api/uploads HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer "
                  + T2Data.token(T2Data.ALICE)
                  + "\r\nContent-Type: multipart/form-data; boundary=b\r\nContent-Length: "
                  + (head.length() + 3_000_000)
                  + "\r\n\r\n"
                  + head)
              .getBytes(StandardCharsets.US_ASCII));
      out.write(new byte[500_000]);
      out.flush();
    }
    assertClean(before);
  }
}
