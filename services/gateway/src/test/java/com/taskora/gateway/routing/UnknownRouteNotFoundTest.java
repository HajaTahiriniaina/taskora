package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.assertNoBodyAfterHead;
import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-RETRAIT-007 — route sans service ({@code /api/internal/**} compris) : 404 de la gateway avec
 * un jeton valide, 401 Lexik inchangé sans jeton valable, aucun amont appelé.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class UnknownRouteNotFoundTest {
  private static final GatewayFixture FIX = GatewayFixture.create(java.util.Map.of());
  private static final String[] METHODS = {
    "GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "PROPFIND"
  };

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired TargetRecorder recorder;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    FIX.writeUpstreams(java.util.Map.of());
    recorder.clear();
  }

  static Stream<String> unknownTargets() {
    return Stream.of(
        "/api/",
        "/api/inconnu",
        "/api/inconnu/1/2",
        "/api/notificationsX",
        "/api/pushX",
        "/api/me/x",
        "/api/import",
        "/api/boards/1/trello-files/x",
        "/api/internal",
        "/api/internal/",
        "/api/internal/x",
        "/api/internal/x?y=1",
        "/api/internal/notifications",
        "/api/internal/storage/inspect",
        "/api//internal/x",
        "/api/internal//x",
        "/api/./internal/x",
        "/api/boards/../internal/x",
        "/api/%2e%2e/internal/x",
        "/api/internal%2Fx",
        "/api/internal%2fx",
        "/api/%69nternal/x",
        "/api/inter%6Eal/x",
        "/api/internal;x=1/y",
        "/api/%252e%252e/internal/x");
  }

  private void assertNoUpstreamCalled() {
    assertThat(recorder.targets()).as("aucune cible d'amont calculée").isEmpty();
    assertThat(FIX.totalHits()).as("aucun amont appelé").isZero();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unknownTargets")
  @DisplayName("SC-RETRAIT-007 — jeton valide : 404 exact pour toutes les méthodes, aucun amont")
  void validTokenGetsTheGatewayNotFound(String target) {
    String bearer = FIX.bearer("camille@exemple.fr");
    for (String method : METHODS) {
      assertNotFound(RawHttp.send(port, method, target, bearer), method, method + " " + target);
    }
    assertNoBodyAfterHead(port, target, bearer);
    assertNoUpstreamCalled();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unknownTargets")
  @DisplayName("SC-RETRAIT-007 — sans jeton, jeton invalide ou expiré : 401 Lexik inchangé")
  void withoutAValidTokenTheLexikRefusalIsUnchanged(String target) {
    String[][] cases = {
      {null, "JWT Token not found"},
      {"Authorization: Bearer a.b.c", "Invalid JWT Token"},
      {"Authorization: Bearer " + FIX.tokens.badSignature("a@exemple.fr"), "Invalid JWT Token"},
      {"Authorization: Bearer " + FIX.tokens.expired("a@exemple.fr"), "Expired JWT Token"}
    };
    for (String[] c : cases) {
      for (String method : new String[] {"GET", "POST", "DELETE"}) {
        RawHttp.Response r =
            c[0] == null
                ? RawHttp.send(port, method, target)
                : RawHttp.send(port, method, target, c[0]);

        assertThat(r.status()).as(method + " " + c[1]).isEqualTo(401);
        assertThat(r.bodyText()).isEqualTo("{\"code\":401,\"message\":\"" + c[1] + "\"}");
        assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(r.header("Content-Type")).isEqualTo("application/json");
      }
    }
    assertNoUpstreamCalled();
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-007 — ni chemin ni chaîne de requête dans la réponse ; journal d'accès sans chaîne de requête")
  void neitherPathNorQueryIsEchoedOrLogged() {
    try (LogCapture logs = new LogCapture()) {
      RawHttp.Response r =
          RawHttp.send(
              port,
              "GET",
              "/api/chemin-marqueur?secret=marqueur-requete",
              FIX.bearer("camille@exemple.fr"));

      assertNotFound(r, "GET", "/api/chemin-marqueur");
      assertThat(r.headers().stream().map(h -> h[0] + ": " + h[1]).toList().toString())
          .doesNotContain("marqueur");
      org.awaitility.Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(logs.all()).contains("GET /api/chemin-marqueur 404"));
      assertThat(logs.all()).doesNotContain("marqueur-requete");
    }
    assertNoUpstreamCalled();
  }

  private byte[] request(String method, String target, long length) {
    return (method
            + " "
            + target
            + " HTTP/1.1\r\nHost: taskora.test\r\n"
            + FIX.bearer("camille@exemple.fr")
            + (length < 0 ? "" : "\r\nContent-Length: " + length)
            + "\r\n\r\n")
        .getBytes(StandardCharsets.ISO_8859_1);
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-007 — POST de 1 Mio non consommé : réponse complète, puis requête suivante servie")
  void unreadBodyDoesNotBreakTheAnswerNorTheNextRequest() throws Exception {
    byte[] body = new byte[1024 * 1024];
    try (Socket socket = new Socket("127.0.0.1", port)) {
      socket.setSoTimeout(30_000);
      OutputStream out = socket.getOutputStream();
      InputStream in = new BufferedInputStream(socket.getInputStream());
      // Écriture à part : la réponse peut arriver avant la fin de l'envoi.
      Thread writer =
          Thread.ofVirtual()
              .start(() -> {
                try {
                  out.write(request("POST", "/api/inconnu", body.length));
                  out.write(body);
                  out.flush();
                } catch (IOException ignored) {
                  // la lecture ci-dessous juge la réponse
                }
              });

      RawHttp.Response first = RawHttp.read(in, "POST");

      assertNotFound(first, "POST", "POST /api/inconnu (1 Mio)");
      assertThat(writer.join(Duration.ofSeconds(30))).isTrue();
      if (!"close".equalsIgnoreCase(first.header("Connection"))) {
        out.write(request("GET", "/api/boards", -1));
        out.flush();
        assertThat(RawHttp.read(in, "GET").bodyText())
            .as("requête suivante sur la même connexion")
            .isEqualTo("BOARD_T1_UPSTREAM");
      }
    }
    assertThat(RawHttp.send(port, "GET", "/api/me", FIX.bearer("camille@exemple.fr")).bodyText())
        .as("requête suivante sur une connexion neuve")
        .isEqualTo("IDENTITY_UPSTREAM");
    assertThat(recorder.targets()).doesNotContain("api:80");
  }
}
