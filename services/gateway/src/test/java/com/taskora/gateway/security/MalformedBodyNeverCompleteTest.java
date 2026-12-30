package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RecordingUpstream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-016 (G-ADR-11) — un corps mal formé ou incomplet n'atteint JAMAIS l'amont comme requête
 * complète : ni bloc final, ni « Content-Length: 0 ». Une action sans corps (archiver) serait sinon
 * exécutée.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MalformedBodyNeverCompleteTest {
  private static final RecordingUpstream UPSTREAM = new RecordingUpstream();
  private static final GatewayFixture FIX = GatewayFixture.create(UPSTREAM.allServices(), "30s");
  private static final List<String> PATHS =
      List.of("/api/auth/login", "/api/boards", "/api/cards/1/archive");

  /** {@code first} part avec l'en-tête, {@code then} après le début éventuel du relais. */
  private record Broken(String name, int contentLength, String first, String then, boolean closes) {
    @Override
    public String toString() {
      return name;
    }
  }

  private static List<Broken> brokenBodies() {
    String mega = "100000\r\n" + "a".repeat(1024 * 1024) + "\r\n";
    return List.of(
        new Broken("taille invalide au premier bloc", -1, "zz\r\nhello\r\n0\r\n\r\n", "", false),
        new Broken(
            "taille invalide après 5 octets", -1, "5\r\nhello\r\n", "zz\r\nx\r\n0\r\n\r\n", false),
        new Broken("taille invalide après 1 Mio", -1, mega, "zz\r\nx\r\n0\r\n\r\n", false),
        new Broken("bloc plus court qu'annoncé", -1, "10\r\nhello\r\n0\r\n\r\n", "", true),
        new Broken("fermeture avant le bloc final", -1, "5\r\nhello\r\n", "", true),
        new Broken("corps plus court que Content-Length", 100, "hello", "", true));
  }

  static Stream<Arguments> cases() {
    return PATHS.stream().flatMap(path -> brokenBodies().stream().map(b -> Arguments.of(path, b)));
  }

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

  private List<RecordingUpstream.Exchange> posts() {
    return UPSTREAM.exchanges().stream().filter(e -> "POST".equals(e.method())).toList();
  }

  private void write(OutputStream out, String text) {
    try {
      out.write(text.getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
    } catch (IOException alreadyRefused) {
      // la gateway a pu répondre et fermer avant la fin de l'envoi
    }
  }

  private String exchange(String path, Broken broken) throws IOException {
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(10_000);
      List<String> headers = new ArrayList<>();
      headers.add(FIX.bearer("camille@exemple.fr"));
      headers.add("Content-Type: application/json");
      if (broken.contentLength() < 0) {
        headers.add("Transfer-Encoding: chunked");
      }
      OutputStream out = socket.getOutputStream();
      out.write(
          RawHttp.head("POST", path, port, broken.contentLength(), headers.toArray(String[]::new)));
      write(out, broken.first());
      if (!broken.then().isEmpty()) {
        awaitRelayStartIfAny();
        write(out, broken.then());
      }
      if (broken.closes()) {
        socket.shutdownOutput();
      }
      try {
        return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
      } catch (SocketException reset) {
        return "";
      }
    }
  }

  /** Laisse au relais le temps de commencer ; un code qui n'ouvre rien reste conforme. */
  private void awaitRelayStartIfAny() {
    long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
    while (posts().isEmpty() && System.nanoTime() < deadline) {
      Thread.onSpinWait();
    }
  }

  @ParameterizedTest(name = "{0} — {1}")
  @MethodSource("cases")
  @DisplayName(
      "SC-GW-016 — corps mal formé ou incomplet : aucune requête complète à l'amont, 400 ou fermeture, requête suivante servie")
  void brokenBodyNeverReachesUpstreamComplete(String path, Broken broken) throws IOException {
    String response = exchange(path, broken);

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(posts()).allMatch(RecordingUpstream.Exchange::over, "requête terminée"));
    assertThat(RawHttp.send(port, "GET", "/api/boards", FIX.bearer("camille@exemple.fr")).status())
        .as("requête suivante")
        .isEqualTo(200);
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(posts())
                .as("requêtes complètes reçues par l'amont : %s", UPSTREAM.describe())
                .noneMatch(RecordingUpstream.Exchange::complete));

    if (broken.closes()) {
      // Le client a fermé son envoi : la réponse peut ne plus pouvoir partir.
      if (!response.isEmpty()) {
        assertThat(response).startsWith("HTTP/1.1 400");
      }
    } else {
      assertThat(response).startsWith("HTTP/1.1 400");
      assertThat(response.substring(response.indexOf("\r\n\r\n") + 4)).as("corps").isEmpty();
    }
  }
}
