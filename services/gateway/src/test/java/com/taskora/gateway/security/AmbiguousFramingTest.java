package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RecordingUpstream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-017 (G-ADR-11 point 3) — cadrage ambigu refusé, aucune requête cachée relayée. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AmbiguousFramingTest {
  private static final RecordingUpstream UPSTREAM = new RecordingUpstream();
  private static final GatewayFixture FIX = GatewayFixture.create(UPSTREAM.allServices(), "30s");
  private static final String HIDDEN =
      "GET /api/auth/smuggled HTTP/1.1\r\nHost: taskora.test\r\n\r\n";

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

  private String send(String framingHeaders, String body) throws IOException {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      String request =
          "POST /api/boards HTTP/1.1\r\nHost: taskora.test\r\n"
              + FIX.bearer("camille@exemple.fr")
              + "\r\nContent-Type: application/json\r\nConnection: close\r\n"
              + framingHeaders
              + "\r\n"
              + body;
      socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
      socket.getOutputStream().flush();
      socket.shutdownOutput();
      try {
        return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
      } catch (SocketException reset) {
        return "";
      }
    }
  }

  static Stream<Arguments> ambiguous() {
    return Stream.of(
        Arguments.of(
            "Content-Length puis Transfer-Encoding",
            "Content-Length: 4\r\nTransfer-Encoding: chunked\r\n",
            "0\r\n\r\n" + HIDDEN),
        Arguments.of(
            "Transfer-Encoding puis Content-Length",
            "Transfer-Encoding: chunked\r\nContent-Length: 4\r\n",
            "0\r\n\r\n" + HIDDEN),
        Arguments.of(
            "deux Content-Length différents",
            "Content-Length: 2\r\nContent-Length: 60\r\n",
            "{}" + HIDDEN),
        Arguments.of("Content-Length négatif", "Content-Length: -1\r\n", HIDDEN),
        Arguments.of("Content-Length non numérique", "Content-Length: abc\r\n", HIDDEN),
        Arguments.of(
            "Transfer-Encoding: xchunked",
            "Transfer-Encoding: xchunked\r\n",
            "0\r\n\r\n" + HIDDEN));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ambiguous")
  @DisplayName("SC-GW-017 — cadrage ambigu : 400 ou fermeture, rien n'est relayé")
  void ambiguousFramingIsRefused(String name, String headers, String body) throws IOException {
    String response = send(headers, body);

    if (!response.isEmpty()) {
      assertThat(response).startsWith("HTTP/1.1 400");
      assertThat(response.indexOf("HTTP/1.1", 1)).as("une seule réponse").isEqualTo(-1);
    }
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(
            () -> assertThat(UPSTREAM.exchanges()).as(UPSTREAM.describe().toString()).isEmpty());
  }

  @Test
  @DisplayName(
      "SC-GW-017 — requête cachée dans un corps bien délimité : une seule requête à l'amont, le texte reste un corps")
  void requestHiddenInABodyStaysABody() throws IOException {
    String response = send("Content-Length: " + HIDDEN.length() + "\r\n", HIDDEN);

    if (!response.isEmpty()) {
      assertThat(response.indexOf("HTTP/1.1", 1)).isEqualTo(-1);
    }
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(UPSTREAM.exchanges())
                .allSatisfy(e -> assertThat(e.target()).isEqualTo("/api/boards"))
                .hasSizeLessThanOrEqualTo(1));
  }
}
