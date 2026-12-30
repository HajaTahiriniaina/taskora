package com.taskora.gateway.transparency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-002 (ordre de reprise R1, en-têtes ajoutés) — la gateway n'invente ni « User-Agent » ni «
 * Accept » ; X-Forwarded-For reste allongé de l'adresse du pair.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NoAddedRequestHeadersTest {
  private static final RawUpstream UPSTREAM = new RawUpstream(NoAddedRequestHeadersTest::answer);
  private static final GatewayFixture FIX = GatewayFixture.create(allServices());

  private static Map<String, String> allServices() {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, UPSTREAM.hostPort()));
    return m;
  }

  private static void answer(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    body.transferTo(OutputStream.nullOutputStream());
    RawUpstream.respond(out, 200, "OK", List.of(), "ok".getBytes(StandardCharsets.UTF_8));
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
  void clear() {
    UPSTREAM.clear();
  }

  private RawUpstream.Request relayed(String method, String... headers) {
    String[] all = new String[headers.length + 1];
    all[0] = FIX.bearer("camille@exemple.fr");
    System.arraycopy(headers, 0, all, 1, headers.length);
    byte[] body = "POST".equals(method) ? "{}".getBytes(StandardCharsets.UTF_8) : null;
    assertThat(RawHttp.send(port, method, "/api/boards", body, all).status()).isEqualTo(200);
    assertThat(UPSTREAM.requests()).hasSize(1);
    return UPSTREAM.requests().getFirst();
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "POST"})
  @DisplayName("SC-GW-002 — User-Agent et Accept absents du client : absents vers l'amont")
  void absentHeadersStayAbsent(String method) {
    RawUpstream.Request seen = relayed(method);

    assertThat(seen.headerNames()).doesNotContain("user-agent", "accept");
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "POST"})
  @DisplayName("SC-GW-002 — User-Agent et Accept présents : relayés à l'identique, une seule fois")
  void presentHeadersPassUnchanged(String method) {
    String agent = "Mozilla/5.0 (test; rv:1.0) Taskora/1";
    String accept = "application/vnd.taskora+json;q=0.9, */*;q=0.1";

    RawUpstream.Request seen = relayed(method, "User-Agent: " + agent, "Accept: " + accept);

    assertThat(seen.header("User-Agent")).isEqualTo(agent);
    assertThat(seen.header("Accept")).isEqualTo(accept);
    assertThat(seen.headerNames()).containsOnlyOnce("user-agent").containsOnlyOnce("accept");
  }

  @ParameterizedTest
  @ValueSource(strings = {"User-Agent: agent-seul/1", "Accept: text/csv"})
  @DisplayName("SC-GW-002 — un seul des deux en-têtes présent : l'autre n'est pas ajouté")
  void onlyTheSentHeaderPasses(String line) {
    String name = line.substring(0, line.indexOf(':'));

    RawUpstream.Request seen = relayed("GET", line);

    assertThat(seen.header(name)).isEqualTo(line.substring(line.indexOf(':') + 2));
    assertThat(seen.headerNames())
        .doesNotContain("User-Agent".equals(name) ? "accept" : "user-agent");
  }

  @ParameterizedTest
  @ValueSource(strings = {"GET", "POST"})
  @DisplayName("SC-GW-002 — X-Forwarded-For garde son comportement : adresse du pair ajoutée")
  void forwardedForIsStillExtended(String method) {
    RawUpstream.Request seen = relayed(method, "X-Forwarded-For: 203.0.113.9");

    assertThat(List.of(seen.header("X-Forwarded-For").split("\\s*,\\s*")))
        .containsExactly("203.0.113.9", "127.0.0.1");
  }
}
