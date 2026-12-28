package com.taskora.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import com.taskora.gateway.support.RecordingUpstream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-011, 024 (ordre de reprise R1, pile journalisée) — abandon du client ou coupure de l'amont
 * : aucune pile d'exception, une ligne courte au plus par échange (hors la ligne d'accès), sans
 * chaîne de requête.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InterruptedExchangesLogTest {
  private static final String QUERY = "?token=QUERYSECRET123&email=jane.doe%40example.test";
  private static final String ACCESS = "com.taskora.gateway.access";
  private static final long HUGE = 100L * 1024 * 1024;

  private static final RecordingUpstream UPSTREAM = new RecordingUpstream();

  /** Sert /api/notifications seulement : réponses coupées au milieu du corps. */
  private static final RawUpstream CUTTING = new RawUpstream(InterruptedExchangesLogTest::cut);

  private static final GatewayFixture FIX = GatewayFixture.create(keys(), "30s");
  private static volatile CountDownLatch cutDone = new CountDownLatch(1);

  private static Map<String, String> keys() {
    Map<String, String> m = UPSTREAM.allKeys();
    m.put("NOTIFICATION_T1_UPSTREAM", CUTTING.hostPort());
    return m;
  }

  private static void cut(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    String rest =
        request.target().contains("half-chunked")
            ? "Transfer-Encoding: chunked\r\n\r\n7\r\npartial\r\n"
            : "Content-Length: 1000\r\n\r\npartial";
    out.write(("HTTP/1.1 200 OK\r\n" + rest).getBytes(StandardCharsets.ISO_8859_1));
    out.flush();
    cutDone.countDown();
    throw new IOException("coupure voulue au milieu du corps");
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void close() {
    UPSTREAM.close();
    CUTTING.close();
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    UPSTREAM.reset();
    cutDone = new CountDownLatch(1);
  }

  private static List<ILoggingEvent> noise(LogCapture logs) {
    return logs.events().stream()
        .filter(e -> e.getLevel().isGreaterOrEqual(Level.INFO))
        .filter(e -> !ACCESS.equals(e.getLoggerName()))
        .toList();
  }

  private static String describe(List<ILoggingEvent> events) {
    return events.stream()
        .map(e ->
            e.getLevel()
                + " "
                + e.getLoggerName()
                + " "
                + e.getFormattedMessage()
                + (e.getThrowableProxy() == null ? "" : " [pile]"))
        .toList()
        .toString();
  }

  /** Observé pendant une seconde après la fin : les événements tardifs comptent aussi. */
  private static void assertQuiet(LogCapture logs) {
    await()
        .during(Duration.ofSeconds(1))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(logs.events())
              .as("aucune pile : %s", describe(noise(logs)))
              .allMatch(e -> e.getThrowableProxy() == null);
          assertThat(noise(logs))
              .as("une ligne au plus : %s", describe(noise(logs)))
              .hasSizeLessThanOrEqualTo(1)
              .allMatch(
                  e ->
                      e.getFormattedMessage().length() <= 300
                          && !e.getFormattedMessage().contains("\n"),
                  "ligne courte");
          assertThat(logs.all())
              .doesNotContain("QUERYSECRET123")
              .doesNotContain("?token=")
              .doesNotContain("jane.doe")
              .doesNotContain("Bearer ey");
        });
  }

  private static void awaitUpstreamDone() {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          assertThat(UPSTREAM.exchanges()).allMatch(RecordingUpstream.Exchange::over);
          assertThat(UPSTREAM.openConnections()).isZero();
        });
  }

  private static void drain(InputStream in) throws IOException {
    try {
      in.transferTo(OutputStream.nullOutputStream());
    } catch (SocketException reset) {
      // connexion coupée par la gateway : fin attendue
    }
  }

  @ParameterizedTest(name = "coupure brutale (RST) : {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-GW-011 — abandon du client pendant l'envoi : aucune pile, une ligne au plus, pas de chaîne de requête")
  void clientAbortsDuringUpload(boolean reset) throws IOException {
    try (LogCapture logs = new LogCapture()) {
      try (Socket socket = new Socket("127.0.0.1", port)) {
        OutputStream out = socket.getOutputStream();
        out.write(
            RawHttp.head(
                "POST",
                "/api/cards/1/attachments" + QUERY,
                port,
                HUGE,
                FIX.bearer("camille@exemple.fr")));
        out.write(new byte[256 * 1024]);
        out.flush();
        await().atMost(Duration.ofSeconds(10)).until(() -> !UPSTREAM.exchanges().isEmpty());
        if (reset) {
          socket.setSoLinger(true, 0);
        }
      }

      awaitUpstreamDone();
      assertQuiet(logs);
    }
  }

  @ParameterizedTest(name = "coupure brutale (RST) : {0}")
  @ValueSource(booleans = {false, true})
  @DisplayName(
      "SC-GW-024 — abandon du client pendant la réponse : aucune pile, une ligne au plus, pas de chaîne de requête")
  void clientAbortsDuringResponse(boolean reset) throws IOException {
    UPSTREAM.mode(RecordingUpstream.Mode.HUGE_RESPONSE);
    try (LogCapture logs = new LogCapture()) {
      try (Socket socket = new Socket("127.0.0.1", port)) {
        socket.setSoTimeout(10_000);
        socket
            .getOutputStream()
            .write(
                RawHttp.head(
                    "GET",
                    "/api/attachments/1/content" + QUERY,
                    port,
                    -1,
                    FIX.bearer("camille@exemple.fr")));
        assertThat(socket.getInputStream().readNBytes(64 * 1024)).hasSize(64 * 1024);
        if (reset) {
          socket.setSoLinger(true, 0);
        }
      }

      awaitUpstreamDone();
      assertQuiet(logs);
    }
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "CLOSE_AFTER_REQUEST, GET",
    "CLOSE_AFTER_REQUEST, POST",
    "RESET_AFTER_REQUEST, GET",
    "RESET_AFTER_REQUEST, POST",
    "RESET_AFTER_HEADERS, POST"
  })
  @DisplayName(
      "SC-GW-011 — l'amont coupe avant la réponse : 502, aucune pile, une ligne au plus, pas de chaîne de requête")
  void upstreamCutsBeforeResponse(RecordingUpstream.Mode mode, String method) throws IOException {
    UPSTREAM.mode(mode);
    byte[] body = "POST".equals(method) ? new byte[256 * 1024] : null;
    try (LogCapture logs = new LogCapture()) {
      assertThat(
              RawHttp.send(
                      port, method, "/api/boards" + QUERY, body, FIX.bearer("camille@exemple.fr"))
                  .status())
          .isEqualTo(502);

      assertQuiet(logs);
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"half-length", "half-chunked"})
  @DisplayName(
      "SC-GW-011 — l'amont coupe pendant la réponse : aucune pile, une ligne au plus, pas de chaîne de requête")
  void upstreamCutsDuringResponse(String mode) throws Exception {
    try (LogCapture logs = new LogCapture();
        Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      socket
          .getOutputStream()
          .write(
              RawHttp.head(
                  "GET",
                  "/api/notifications/" + mode + QUERY,
                  port,
                  -1,
                  FIX.bearer("camille@exemple.fr")));

      drain(socket.getInputStream());

      assertThat(cutDone.await(10, TimeUnit.SECONDS)).isTrue();
      assertQuiet(logs);
    }
  }

  @Test
  @DisplayName(
      "SC-GW-024 — 20 abandons d'envoi d'affilée : aucune pile, au plus une ligne par échange")
  void repeatedAbortsStayQuiet() throws IOException {
    try (LogCapture logs = new LogCapture()) {
      for (int i = 0; i < 20; i++) {
        int before = UPSTREAM.exchanges().size();
        try (Socket socket = new Socket("127.0.0.1", port)) {
          OutputStream out = socket.getOutputStream();
          out.write(
              RawHttp.head(
                  "POST",
                  "/api/cards/1/attachments" + QUERY,
                  port,
                  HUGE,
                  FIX.bearer("camille@exemple.fr")));
          out.write(new byte[64 * 1024]);
          out.flush();
          await().atMost(Duration.ofSeconds(10)).until(() -> UPSTREAM.exchanges().size() > before);
        }
      }

      awaitUpstreamDone();
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(logs.events()).allMatch(e -> e.getThrowableProxy() == null, "aucune pile");
            assertThat(noise(logs)).hasSizeLessThanOrEqualTo(20);
            assertThat(logs.all()).doesNotContain("QUERYSECRET123");
          });
    }
  }
}
