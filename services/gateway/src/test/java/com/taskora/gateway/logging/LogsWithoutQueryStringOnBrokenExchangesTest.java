package com.taskora.gateway.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-011 — échanges interrompus : ni l'amont qui coupe au milieu du corps, ni un corps {@code
 * chunked} mal formé ne doivent faire écrire la chaîne de requête, quels que soient le niveau et le
 * journaliseur (message, trace, exceptions supprimées).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LogsWithoutQueryStringOnBrokenExchangesTest {
  private static volatile CountDownLatch received = new CountDownLatch(1);

  private static final RawUpstream UPSTREAM =
      new RawUpstream(LogsWithoutQueryStringOnBrokenExchangesTest::answer);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM));

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  /** « half-… » : réponse commencée puis connexion coupée. Sinon : 200 après le corps. */
  private static void answer(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    received.countDown();
    if (request.target().contains("half-length")) {
      cut(out, "Content-Length: 1000\r\n\r\npartial");
    }
    if (request.target().contains("half-chunked")) {
      cut(out, "Transfer-Encoding: chunked\r\n\r\n7\r\npartial\r\n");
    }
    body.transferTo(OutputStream.nullOutputStream());
    RawUpstream.respond(out, 200, "OK", List.of(), "ok".getBytes(StandardCharsets.UTF_8));
  }

  private static void cut(OutputStream out, String rest) throws IOException {
    out.write(("HTTP/1.1 200 OK\r\n" + rest).getBytes(StandardCharsets.ISO_8859_1));
    out.flush();
    throw new IOException("coupure voulue au milieu du corps");
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @AfterAll
  static void closeUpstream() {
    UPSTREAM.close();
  }

  @LocalServerPort int port;

  /** Aucune trace de la requête, y compris pour les événements émis après la fin de l'échange. */
  private static void assertNoQueryStringLogged(LogCapture logs) {
    await()
        .during(Duration.ofSeconds(2))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(logs.all())
                .doesNotContain("QUERYSECRET123")
                .doesNotContain("?token=")
                .doesNotContain("jane.doe"));
  }

  private static byte[] readUntilClosed(InputStream in) throws IOException {
    try {
      return in.readAllBytes();
    } catch (SocketException e) {
      return new byte[0];
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"half-length", "half-chunked"})
  @DisplayName(
      "SC-GW-011 — l'amont coupe au milieu du corps : aucune chaîne de requête dans les journaux, réponse visiblement tronquée")
  void upstreamCutsMidBody(String mode) throws IOException {
    String target = "/api/boards/" + mode + "?token=QUERYSECRET123&email=jane.doe%40example.test";

    try (LogCapture logs = new LogCapture();
        Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      socket
          .getOutputStream()
          .write(RawHttp.head("GET", target, port, -1, FIX.bearer("camille@exemple.fr")));

      String response =
          new String(readUntilClosed(socket.getInputStream()), StandardCharsets.ISO_8859_1);

      // Jamais terminée proprement : ni les 1000 octets annoncés, ni le bloc final.
      assertThat(response).startsWith("HTTP/1.1 200").doesNotEndWith("0\r\n\r\n");
      assertThat(response.length()).isLessThan(1000);
      assertNoQueryStringLogged(logs);
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/api/auth/login", "/api/boards"})
  @DisplayName(
      "SC-GW-011 — POST chunked, taille de bloc invalide d'emblée : aucune chaîne de requête dans les journaux")
  void malformedFirstChunk(String path) throws IOException {
    try (LogCapture logs = new LogCapture();
        Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      OutputStream out = socket.getOutputStream();
      out.write(chunkedHead(path));
      out.write("zz\r\nhello\r\n0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
      out.flush();

      readUntilClosed(socket.getInputStream());

      assertNoQueryStringLogged(logs);
    }
  }

  @Test
  @DisplayName(
      "SC-GW-011 — POST chunked mal formé après le début du relais : aucune chaîne de requête dans les journaux")
  void malformedChunkWhileRelaying() throws Exception {
    received = new CountDownLatch(1);
    try (LogCapture logs = new LogCapture();
        Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      OutputStream out = socket.getOutputStream();
      out.write(chunkedHead("/api/boards"));
      out.write("5\r\nhello\r\n".getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
      assertThat(received.await(10, TimeUnit.SECONDS)).as("relais commencé").isTrue();
      out.write("zz\r\nhello\r\n0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
      out.flush();

      readUntilClosed(socket.getInputStream());

      assertNoQueryStringLogged(logs);
    }
  }

  private byte[] chunkedHead(String path) {
    return RawHttp.head(
        "POST",
        path + "?token=QUERYSECRET123",
        port,
        -1,
        FIX.bearer("camille@exemple.fr"),
        "Content-Type: application/json",
        "Transfer-Encoding: chunked");
  }
}
