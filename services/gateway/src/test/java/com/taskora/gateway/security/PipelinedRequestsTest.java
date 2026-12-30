package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-016, 017, 021 (ordre de reprise R1) — requêtes en pipeline : une requête mal formée qui
 * suit des requêtes valides sur la même connexion ne coupe jamais leurs réponses. Chacune est reçue
 * entière et dans l'ordre, puis la fautive reçoit 400 (corps vide) et la connexion est fermée.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PipelinedRequestsTest {
  private static final String FAULTY = "/api/cards/1/archive";
  private static final String BAD_FIRST_CHUNK = "zz\r\nhello\r\n0\r\n\r\n";
  private static final String BAD_SECOND_CHUNK = "5\r\nhello\r\nzz\r\nx\r\n0\r\n\r\n";

  /** Requêtes reçues en entier par l'amont : « MÉTHODE cible ». */
  private static final List<String> COMPLETED = new CopyOnWriteArrayList<>();

  private static final Map<String, CountDownLatch> GATES =
      new java.util.concurrent.ConcurrentHashMap<>();

  private static final RawUpstream UPSTREAM = new RawUpstream(PipelinedRequestsTest::answer);
  private static final GatewayFixture FIX = GatewayFixture.create(allServices(), "3s");

  private static Map<String, String> allServices() {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, UPSTREAM.hostPort()));
    return m;
  }

  /**
   * « slow » : répond quand le test l'autorise. « drop » : ferme alors sans répondre. « cut » :
   * ferme alors au milieu du corps. « never » : ne répond pas avant la fin du test.
   */
  private static void answer(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    String target = request.target();
    body.transferTo(OutputStream.nullOutputStream());
    COMPLETED.add(request.method() + " " + target);
    if (target.contains("slow")
        || target.contains("drop")
        || target.contains("cut")
        || target.contains("never")) {
      awaitGate(target);
    }
    if (target.contains("drop") || target.contains("never")) {
      throw new IOException("fermeture voulue sans réponse");
    }
    if (target.contains("cut")) {
      out.write(
          "HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\npartial"
              .getBytes(StandardCharsets.ISO_8859_1));
      out.flush();
      throw new IOException("coupure voulue au milieu du corps");
    }
    int status = "POST".equals(request.method()) ? 201 : 200;
    RawUpstream.respond(out, status, "OK", List.of(), target.getBytes(StandardCharsets.ISO_8859_1));
  }

  private static CountDownLatch gate(String target) {
    return GATES.computeIfAbsent(target, t -> new CountDownLatch(1));
  }

  private static void awaitGate(String target) throws IOException {
    try {
      if (!gate(target).await(20, TimeUnit.SECONDS)) {
        throw new IOException("barrière jamais ouverte : " + target);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException(e);
    }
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
    UPSTREAM.clear();
    COMPLETED.clear();
    GATES.clear();
  }

  @AfterEach
  void release() {
    GATES.values().forEach(CountDownLatch::countDown);
  }

  private byte[] request(String method, String target, String body, String... extra) {
    StringBuilder sb = new StringBuilder();
    sb.append(method).append(' ').append(target).append(" HTTP/1.1\r\n");
    sb.append("Host: taskora.test:").append(port).append("\r\n");
    sb.append(FIX.bearer("camille@exemple.fr")).append("\r\n");
    for (String line : extra) {
      sb.append(line).append("\r\n");
    }
    sb.append("\r\n").append(body);
    return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
  }

  private byte[] get(String target) {
    return request("GET", target, "");
  }

  private byte[] faulty(String chunks) {
    return request(
        "POST", FAULTY, chunks, "Content-Type: application/json", "Transfer-Encoding: chunked");
  }

  private static byte[] concat(byte[]... parts) throws IOException {
    ByteArrayOutputStream all = new ByteArrayOutputStream();
    for (byte[] part : parts) {
      all.write(part);
    }
    return all.toByteArray();
  }

  private static void send(Socket socket, byte[] bytes) throws IOException {
    socket.getOutputStream().write(bytes);
    socket.getOutputStream().flush();
  }

  private void awaitReceived(String exchange) {
    await().atMost(Duration.ofSeconds(10)).until(() -> COMPLETED.contains(exchange));
  }

  /** Tant qu'une réponse est attendue, la gateway n'écrit rien et ne ferme pas. */
  private static void assertStillOpenAndSilent(Socket socket, InputStream in) throws IOException {
    socket.setSoTimeout(700);
    in.mark(1);
    assertThatThrownBy(in::read)
        .as("connexion gardée ouverte tant que la réponse précédente est attendue")
        .isInstanceOf(SocketTimeoutException.class);
    socket.setSoTimeout(10_000);
  }

  private static void assertFull(InputStream in, int status, String body) throws IOException {
    RawHttp.Response response = RawHttp.read(in, "GET");
    assertThat(response.status()).isEqualTo(status);
    assertThat(response.bodyText()).isEqualTo(body);
    assertThat(response.header("Content-Length"))
        .isEqualTo(Integer.toString(body.getBytes(StandardCharsets.UTF_8).length));
  }

  private static void assertRefusedThenClosed(InputStream in) throws IOException {
    RawHttp.Response refusal = RawHttp.read(in, "POST");
    assertThat(refusal.status()).isEqualTo(400);
    assertThat(refusal.body()).isEmpty();
    assertThat(refusal.header("Content-Length")).isEqualTo("0");
    assertThat(readToEnd(in)).as("rien après le 400").isEmpty();
  }

  private static byte[] readToEnd(InputStream in) throws IOException {
    try {
      return in.readAllBytes();
    } catch (SocketException reset) {
      return new byte[0];
    }
  }

  private void assertFaultyNeverComplete() {
    await()
        .during(Duration.ofMillis(500))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(COMPLETED).as("fautive jamais complète").doesNotContain("POST " + FAULTY));
  }

  private Socket connect() throws IOException {
    Socket socket = new Socket("127.0.0.1", port);
    socket.setSoTimeout(10_000);
    return socket;
  }

  @ParameterizedTest
  @ValueSource(strings = {BAD_FIRST_CHUNK, BAD_SECOND_CHUNK})
  @DisplayName(
      "SC-GW-016 — GET lent puis POST chunked à bloc invalide : première réponse entière, puis 400, puis fermeture")
  void slowGetThenMalformedPost(String chunks) throws IOException {
    try (Socket socket = connect()) {
      InputStream in = new BufferedInputStream(socket.getInputStream());
      send(socket, get("/api/boards/slow"));
      awaitReceived("GET /api/boards/slow");
      send(socket, faulty(chunks));

      assertStillOpenAndSilent(socket, in);
      gate("/api/boards/slow").countDown();

      assertFull(in, 200, "/api/boards/slow");
      assertRefusedThenClosed(in);
    }
    assertFaultyNeverComplete();
    assertThat(COMPLETED).containsExactly("GET /api/boards/slow");
    assertThat(RawHttp.send(port, "GET", "/api/boards", FIX.bearer("camille@exemple.fr")).status())
        .as("connexion suivante")
        .isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-GW-016 — deux requêtes valides puis une invalide : deux réponses entières dans l'ordre, puis 400, chaque valide vue une fois")
  void twoValidThenMalformed() throws IOException {
    try (Socket socket = connect()) {
      InputStream in = new BufferedInputStream(socket.getInputStream());
      send(
          socket, concat(get("/api/boards/slow-1"), get("/api/boards/2"), faulty(BAD_FIRST_CHUNK)));
      awaitReceived("GET /api/boards/slow-1");

      assertStillOpenAndSilent(socket, in);
      gate("/api/boards/slow-1").countDown();

      assertFull(in, 200, "/api/boards/slow-1");
      assertFull(in, 200, "/api/boards/2");
      assertRefusedThenClosed(in);
    }
    assertFaultyNeverComplete();
    assertThat(COMPLETED).containsExactly("GET /api/boards/slow-1", "GET /api/boards/2");
  }

  @Test
  @DisplayName(
      "SC-GW-021 — écriture relayée puis requête invalide : écriture vue une seule fois, sa réponse est reçue, puis 400")
  void relayedWriteThenMalformed() throws IOException {
    String json = "{\"name\":\"x\"}";
    try (Socket socket = connect()) {
      InputStream in = new BufferedInputStream(socket.getInputStream());
      send(
          socket,
          request(
              "POST",
              "/api/boards/slow-write",
              json,
              "Content-Type: application/json",
              "Content-Length: " + json.length()));
      awaitReceived("POST /api/boards/slow-write");
      send(socket, faulty(BAD_FIRST_CHUNK));

      assertStillOpenAndSilent(socket, in);
      gate("/api/boards/slow-write").countDown();

      assertFull(in, 201, "/api/boards/slow-write");
      assertRefusedThenClosed(in);
    }
    assertFaultyNeverComplete();
    assertThat(COMPLETED).containsExactly("POST /api/boards/slow-write");
  }

  @Test
  @DisplayName(
      "SC-GW-017 — deux requêtes valides en pipeline : deux réponses dans l'ordre, connexion utilisable ensuite")
  void twoValidInOrder() throws IOException {
    try (Socket socket = connect()) {
      InputStream in = new BufferedInputStream(socket.getInputStream());
      send(socket, concat(get("/api/boards/slow-1"), get("/api/boards/2")));
      awaitReceived("GET /api/boards/slow-1");
      gate("/api/boards/slow-1").countDown();

      assertFull(in, 200, "/api/boards/slow-1");
      assertFull(in, 200, "/api/boards/2");
      send(socket, get("/api/boards/3"));
      assertFull(in, 200, "/api/boards/3");
    }
    assertThat(COMPLETED)
        .containsExactly("GET /api/boards/slow-1", "GET /api/boards/2", "GET /api/boards/3");
  }

  @ParameterizedTest(name = "{0} → {1}")
  @org.junit.jupiter.params.provider.CsvSource({"drop, 502", "never, 504"})
  @DisplayName(
      "SC-GW-016 — réponse en attente que l'amont ne donne pas (coupure : 502 ; silence : 504 au délai), puis 400 et fermeture")
  void pendingResponseFailsThenMalformed(String mode, int status) throws IOException {
    String target = "/api/boards/" + mode;
    try (Socket socket = connect()) {
      InputStream in = new BufferedInputStream(socket.getInputStream());
      send(socket, get(target));
      awaitReceived("GET " + target);
      send(socket, faulty(BAD_FIRST_CHUNK));

      assertStillOpenAndSilent(socket, in);
      if ("drop".equals(mode)) {
        gate(target).countDown();
      }

      assertFull(in, status, "{\"error\":\"Erreur interne du serveur.\"}");
      assertRefusedThenClosed(in);
    }
    assertFaultyNeverComplete();
    assertThat(COMPLETED).containsExactly("GET " + target);
  }

  @Test
  @DisplayName(
      "SC-GW-016 — réponse en attente coupée au milieu par l'amont : réponse visiblement tronquée, aucun 400 collé à sa suite, fermeture")
  void pendingResponseCutMidBodyThenMalformed() throws IOException {
    try (Socket socket = connect()) {
      InputStream in = new BufferedInputStream(socket.getInputStream());
      send(socket, get("/api/boards/cut"));
      awaitReceived("GET /api/boards/cut");
      send(socket, faulty(BAD_FIRST_CHUNK));
      gate("/api/boards/cut").countDown();

      String received = new String(readToEnd(in), StandardCharsets.ISO_8859_1);

      assertThat(received).doesNotContain("HTTP/1.1 400");
      assertThat(received.length()).isLessThan(1000);
    }
    assertFaultyNeverComplete();
  }
}
