package com.taskora.gateway.transparency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * SC-GW-002 — tailles acceptées par nginx. {@code frontend/nginx.conf} ne fixe pas {@code
 * large_client_header_buffers} : défaut « 4 8k ». Ligne de requête et champ d'en-tête tiennent
 * chacun dans un tampon de 8192 octets (CRLF compris) ; les en-têtes en remplissent au plus quatre.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NginxSizeLimitsTest {
  private static final int MAX_LINE = 8190;

  private static final RawUpstream UPSTREAM = new RawUpstream(NginxSizeLimitsTest::ok);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM));

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  private static void ok(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    RawUpstream.respond(out, 200, "OK", List.of(), "ok".getBytes(StandardCharsets.UTF_8));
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

  @BeforeEach
  void clear() {
    UPSTREAM.clear();
  }

  /** Cible telle que « GET cible HTTP/1.1 » fasse {@code lineLength} octets, CRLF non compris. */
  private static String targetForLine(String prefix, int lineLength) {
    return prefix + "a".repeat(lineLength - "GET  HTTP/1.1".length() - prefix.length());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/api/boards?q=", "/api/boards/"})
  @DisplayName("SC-GW-002 — ligne de requête de 8190 octets (limite de nginx) relayée entière")
  void longestRequestLineIsRelayed(String prefix) {
    String target = targetForLine(prefix, MAX_LINE);

    RawHttp.Response r = RawHttp.send(port, "GET", target, FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(200);
    assertThat(UPSTREAM.requests()).extracting(RawUpstream.Request::target).containsExactly(target);
  }

  @ParameterizedTest(name = "{0} champ(s) de {1} octets")
  @CsvSource({"1, 8190", "3, 8190", "4, 7900"})
  @DisplayName("SC-GW-002 — en-têtes jusqu'aux tampons de nginx (4 × 8 Kio) relayés entiers")
  void largeHeadersAreRelayed(int count, int fieldLength) {
    List<String> lines = new ArrayList<>();
    lines.add(FIX.bearer("camille@exemple.fr"));
    lines.add("X-Real-IP: 203.0.113.9");
    lines.add("X-Forwarded-For: 203.0.113.9");
    lines.add("X-Forwarded-Proto: https");
    String value = "c".repeat(fieldLength - "X-Big-0: ".length());
    for (int i = 0; i < count; i++) {
      lines.add("X-Big-" + i + ": " + value);
    }

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", lines.toArray(String[]::new));

    assertThat(r.status()).isEqualTo(200);
    assertThat(UPSTREAM.requests()).hasSize(1);
    for (int i = 0; i < count; i++) {
      assertThat(UPSTREAM.requests().getFirst().header("X-Big-" + i)).isEqualTo(value);
    }
  }

  @Test
  @DisplayName("SC-GW-002 — ligne de requête au-delà de la limite de nginx : 414, rien à l'amont")
  void tooLongRequestLineIsRefused() {
    RawHttp.Response r =
        RawHttp.send(
            port, "GET", targetForLine("/api/boards?q=", 9_000), FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isIn(414, 431);
    assertThat(UPSTREAM.requests()).isEmpty();
  }

  @Test
  @DisplayName("SC-GW-002 — en-têtes bien au-delà de 4 × 8 Kio : 431, rien à l'amont")
  void tooLargeHeadersAreRefused() {
    List<String> lines = new ArrayList<>();
    lines.add(FIX.bearer("camille@exemple.fr"));
    for (int i = 0; i < 6; i++) {
      lines.add("X-Big-" + i + ": " + "c".repeat(8_000));
    }

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", lines.toArray(String[]::new));

    assertThat(r.status()).isIn(414, 431);
    assertThat(UPSTREAM.requests()).isEmpty();
  }
}
