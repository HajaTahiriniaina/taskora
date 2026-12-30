package com.taskora.gateway.transparency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RecordingUpstream;
import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-024 — abandon du client : la connexion vers l'amont est fermée en 5 s au plus. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ClientAbortTest {
  private static final RecordingUpstream UPSTREAM = new RecordingUpstream();
  private static final GatewayFixture FIX = GatewayFixture.create(UPSTREAM.allServices(), "60s");
  private static final long SIZE = 100L * 1024 * 1024;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void close() {
    UPSTREAM.close();
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    UPSTREAM.reset();
  }

  private void abortUpload() throws IOException {
    int before = UPSTREAM.exchanges().size();
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket
          .getOutputStream()
          .write(
              RawHttp.head(
                  "POST",
                  "/api/cards/1/attachments",
                  port,
                  SIZE,
                  FIX.bearer("camille@exemple.fr")));
      socket.getOutputStream().write(new byte[256 * 1024]);
      socket.getOutputStream().flush();
      await().atMost(Duration.ofSeconds(10)).until(() -> UPSTREAM.exchanges().size() > before);
    }
  }

  private void abortDownload() throws IOException {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      socket
          .getOutputStream()
          .write(
              RawHttp.head(
                  "GET", "/api/attachments/1/content", port, -1, FIX.bearer("camille@exemple.fr")));
      assertThat(socket.getInputStream().readNBytes(64 * 1024)).hasSize(64 * 1024);
    }
  }

  private static void awaitAllClosed() {
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(UPSTREAM.exchanges()).allMatch(RecordingUpstream.Exchange::over, "close");
          assertThat(UPSTREAM.openConnections()).as("connexions vers l'amont").isZero();
        });
  }

  @Test
  @DisplayName(
      "SC-GW-024 — envoi abandonné : connexion amont fermée en 5 s, envoi jamais vu comme complet")
  void abortedUploadIsClosedAndNeverComplete() throws IOException {
    abortUpload();

    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(UPSTREAM.exchanges()).allMatch(RecordingUpstream.Exchange::over, "fini"));
    assertThat(UPSTREAM.exchanges()).noneMatch(RecordingUpstream.Exchange::complete);
  }

  @Test
  @DisplayName("SC-GW-024 — téléchargement de 100 Mio abandonné : connexion amont fermée en 5 s")
  void abortedDownloadClosesUpstream() throws IOException {
    UPSTREAM.mode(RecordingUpstream.Mode.HUGE_RESPONSE);

    abortDownload();

    awaitAllClosed();
  }

  @Test
  @DisplayName("SC-GW-024 — 200 abandons : aucune connexion perdue, la requête suivante est servie")
  void twoHundredAbortsLeakNoConnection() throws IOException {
    for (int i = 0; i < 100; i++) {
      UPSTREAM.mode(RecordingUpstream.Mode.RESPOND);
      abortUpload();
      UPSTREAM.mode(RecordingUpstream.Mode.HUGE_RESPONSE);
      abortDownload();
    }

    awaitAllClosed();
    UPSTREAM.mode(RecordingUpstream.Mode.RESPOND);
    assertThat(
            RawHttp.send(port, "GET", "/api/boards", FIX.bearer("camille@exemple.fr")).bodyText())
        .isEqualTo("ok");
  }
}
