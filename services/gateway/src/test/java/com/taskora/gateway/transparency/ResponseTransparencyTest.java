package com.taskora.gateway.transparency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RawUpstream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-002 (corpus réduit de G0) — la gateway relaie statut, en-têtes et corps à l'identique
 * (G-ADR-5). Tous les amonts sont un même amont sur socket qui écrit ses réponses octet par octet.
 * Le miroir complet (corpus compat de chaque service) est de G1.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ResponseTransparencyTest {
  private static final byte[] BINARY = binary();
  private static final RawUpstream UPSTREAM = new RawUpstream(ResponseTransparencyTest::script);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM));

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  private static byte[] binary() {
    byte[] b = new byte[4096];
    new Random(42).nextBytes(b);
    return b;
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

  private static void script(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    String target = request.target();
    String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
    switch (path) {
      case "/api/notifications/r301" ->
          RawUpstream.respond(
              out,
              301,
              "Moved Permanently",
              List.of(
                  "Location: /uploads/a%2Fb?x[1]=y&z=%E2%82%AC",
                  "Cache-Control: private, max-age=0",
                  "Content-Type: text/html; charset=iso-8859-1"),
              "<a href=\"/uploads/a%2Fb\">moved</a>".getBytes(StandardCharsets.UTF_8));
      case "/api/notifications/r302" ->
          RawUpstream.respond(
              out, 302, "Found", List.of("Location: http://api:80/api/boards/1?a=b"), new byte[0]);
      case "/api/notifications/nocontent" ->
          RawUpstream.respond(out, 204, "No Content", List.of(), null);
      case "/api/notifications/head" ->
          RawUpstream.respond(
              out,
              200,
              "OK",
              List.of(
                  "Content-Length: 1234",
                  "Content-Type: application/pdf",
                  "Content-Disposition: attachment; filename=\"r.pdf\"",
                  "Allow: GET, HEAD"),
              null);
      case "/api/notifications/headers" ->
          RawUpstream.respond(
              out,
              405,
              "Method Not Allowed",
              List.of(
                  "Content-Type: application/json",
                  "Cache-Control: no-cache, private",
                  "Content-Disposition: attachment; filename*=UTF-8''r%C3%A9sum%C3%A9.pdf",
                  "Allow: GET, HEAD, OPTIONS",
                  "WWW-Authenticate: Bearer realm=\"amont\"",
                  "X-Content-Type-Options: nosniff",
                  "Content-Security-Policy: default-src 'none'",
                  "ETag: \"abc\"",
                  "Set-Cookie: a=1; Path=/; HttpOnly",
                  "Set-Cookie: b=2; Path=/api"),
              "{\"error\":\"x\"}".getBytes(StandardCharsets.UTF_8));
      case "/api/notifications/bare" ->
          RawUpstream.respond(
              out,
              200,
              "OK",
              List.of("Content-Type: text/plain"),
              "ok".getBytes(StandardCharsets.UTF_8));
      case "/api/notifications/chunked" -> {
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nTransfer-Encoding: chunked\r\n\r\n"
                    + "5\r\nhello\r\n6\r\n world\r\n0\r\n\r\n")
                .getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
      }
      case "/api/notifications/binary" ->
          RawUpstream.respond(
              out, 200, "OK", List.of("Content-Type: application/octet-stream"), BINARY);
      case "/api/notifications/status500" ->
          RawUpstream.respond(
              out,
              500,
              "Internal Server Error",
              List.of("Content-Type: text/html; charset=UTF-8"),
              "<h1>amont</h1>".getBytes(StandardCharsets.UTF_8));
      case "/api/notifications/digest" -> {
        MessageDigest sha = sha256();
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        body.transferTo(all);
        byte[] received = all.toByteArray();
        String json =
            "{\"length\":"
                + received.length
                + ",\"sha256\":\""
                + HexFormat.of().formatHex(sha.digest(received))
                + "\",\"contentType\":\""
                + request.header("Content-Type")
                + "\"}";
        RawUpstream.respond(
            out,
            200,
            "OK",
            List.of("Content-Type: application/json"),
            json.getBytes(StandardCharsets.UTF_8));
      }
      default ->
          RawUpstream.respond(
              out,
              200,
              "OK",
              List.of("Content-Type: text/plain"),
              target.getBytes(StandardCharsets.UTF_8));
    }
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private RawHttp.Response call(String method, String target, String... headers) {
    String[] all = new String[headers.length + 1];
    all[0] = FIX.bearer("camille@exemple.fr");
    System.arraycopy(headers, 0, all, 1, headers.length);
    return RawHttp.send(port, method, target, all);
  }

  @Test
  @DisplayName(
      "SC-GW-002 — 301 : Location relatif relayé octet pour octet, corps et en-têtes intacts")
  void redirect301IsRelayedUntouched() {
    RawHttp.Response r = call("GET", "/api/notifications/r301");

    assertThat(r.status()).isEqualTo(301);
    assertThat(r.header("Location")).isEqualTo("/uploads/a%2Fb?x[1]=y&z=%E2%82%AC");
    assertThat(r.header("Cache-Control")).isEqualTo("private, max-age=0");
    assertThat(r.header("Content-Type")).isEqualTo("text/html; charset=iso-8859-1");
    assertThat(r.bodyText()).isEqualTo("<a href=\"/uploads/a%2Fb\">moved</a>");
    assertThat(r.header("Content-Length")).isEqualTo(String.valueOf(r.body().length));
  }

  @Test
  @DisplayName("SC-GW-002 — 302 : Location absolu vers l'hôte interne NON réécrit")
  void redirect302AbsoluteLocationIsNotRewritten() {
    RawHttp.Response r = call("GET", "/api/notifications/r302");

    assertThat(r.status()).isEqualTo(302);
    assertThat(r.header("Location")).isEqualTo("http://api:80/api/boards/1?a=b");
    assertThat(r.headers("Location")).hasSize(1);
  }

  @Test
  @DisplayName("SC-GW-002 — 204 : aucun corps, aucun Content-Length ni Transfer-Encoding ajouté")
  void noContentStaysEmpty() {
    RawHttp.Response r = call("DELETE", "/api/notifications/nocontent");

    assertThat(r.status()).isEqualTo(204);
    assertThat(r.body()).isEmpty();
    assertThat(r.hasHeader("Content-Length")).isFalse();
    assertThat(r.hasHeader("Transfer-Encoding")).isFalse();
  }

  @Test
  @DisplayName("SC-GW-002 — HEAD : Content-Length de l'amont conservé, aucun corps")
  void headKeepsContentLengthWithoutBody() {
    RawHttp.Response r = call("HEAD", "/api/notifications/head");

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.header("Content-Length")).isEqualTo("1234");
    assertThat(r.header("Content-Type")).isEqualTo("application/pdf");
    assertThat(r.header("Content-Disposition")).isEqualTo("attachment; filename=\"r.pdf\"");
    assertThat(r.header("Allow")).isEqualTo("GET, HEAD");
    assertThat(r.body()).isEmpty();
    assertThat(UPSTREAM.requests()).extracting(RawUpstream.Request::method).containsExactly("HEAD");
  }

  @Test
  @DisplayName(
      "SC-GW-002 — statut, Content-Type, Cache-Control, Content-Disposition, Allow, WWW-Authenticate, Set-Cookie identiques")
  void headersAreRelayedAsIs() {
    RawHttp.Response r = call("POST", "/api/notifications/headers");

    assertThat(r.status()).isEqualTo(405);
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.header("Content-Disposition"))
        .isEqualTo("attachment; filename*=UTF-8''r%C3%A9sum%C3%A9.pdf");
    assertThat(r.header("Allow")).isEqualTo("GET, HEAD, OPTIONS");
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer realm=\"amont\"");
    assertThat(r.header("X-Content-Type-Options")).isEqualTo("nosniff");
    assertThat(r.header("Content-Security-Policy")).isEqualTo("default-src 'none'");
    assertThat(r.header("ETag")).isEqualTo("\"abc\"");
    assertThat(r.headers("Set-Cookie")).containsExactly("a=1; Path=/; HttpOnly", "b=2; Path=/api");
    assertThat(r.bodyText()).isEqualTo("{\"error\":\"x\"}");
  }

  @Test
  @DisplayName(
      "SC-GW-002 — aucun en-tête de sécurité, de cache ou CORS ajouté à une réponse qui n'en porte pas")
  void noHeaderIsAdded() {
    RawHttp.Response r = call("GET", "/api/notifications/bare");

    for (String added :
        List.of(
            "Cache-Control",
            "Pragma",
            "Expires",
            "X-Frame-Options",
            "X-XSS-Protection",
            "X-Content-Type-Options",
            "Strict-Transport-Security",
            "Referrer-Policy",
            "Content-Security-Policy",
            "Access-Control-Allow-Origin",
            "Access-Control-Allow-Credentials",
            "Vary",
            "Forwarded",
            "Via")) {
      assertThat(r.hasHeader(added)).as("en-tête ajouté : " + added).isFalse();
    }
    assertThat(r.header("Content-Type")).isEqualTo("text/plain");
    assertThat(r.bodyText()).isEqualTo("ok");
  }

  @Test
  @DisplayName("SC-GW-002 — réponse chunked de l'amont relayée en chunked, corps identique")
  void chunkedResponseStaysChunked() {
    RawHttp.Response r = call("GET", "/api/notifications/chunked");

    assertThat(r.bodyText()).isEqualTo("hello world");
    assertThat(r.header("Transfer-Encoding")).isEqualToIgnoringCase("chunked");
    assertThat(r.hasHeader("Content-Length")).isFalse();
  }

  @Test
  @DisplayName("SC-GW-002 — corps binaire (tous octets) relayé à l'octet près")
  void binaryBodyIsRelayedByteForByte() {
    RawHttp.Response r = call("GET", "/api/notifications/binary");

    assertThat(r.body()).isEqualTo(BINARY);
    assertThat(r.header("Content-Type")).isEqualTo("application/octet-stream");
  }

  @Test
  @DisplayName(
      "SC-GW-002 — 500 de l'amont (corps HTML) relayé tel quel, sans forme d'erreur de la gateway")
  void upstreamServerErrorIsRelayedAsIs() {
    RawHttp.Response r = call("GET", "/api/notifications/status500");

    assertThat(r.status()).isEqualTo(500);
    assertThat(r.bodyText()).isEqualTo("<h1>amont</h1>");
    assertThat(r.header("Content-Type")).isEqualTo("text/html; charset=UTF-8");
  }

  static Stream<String> rawTargets() {
    return Stream.of(
        "/api/notifications/a%2Fb",
        "/api/notifications/a%2fb%2Fc",
        "/api/notifications/a%20b",
        "/api/notifications/%7Euser",
        "/api/notifications/x?cf[1]=b&cf[2][]=c",
        "/api/notifications?q=%E2%82%AC&r=%e2%82%ac",
        "/api/notifications?a=1&a=2&b",
        "/api/notifications?x=a+b&y=%2B",
        "/api/notifications?%zz",
        "/api/notifications?q=%E9",
        "/api/notifications?");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rawTargets")
  @DisplayName(
      "SC-GW-002 — chemin et chaîne de requête transmis sous forme brute (%2F, crochets, U19, U22)")
  void rawTargetReachesUpstreamUnchanged(String target) {
    RawHttp.Response r = call("GET", target);

    assertThat(r.status()).isEqualTo(200);
    assertThat(UPSTREAM.requests()).extracting(RawUpstream.Request::target).containsExactly(target);
    assertThat(r.bodyText()).isEqualTo(target);
  }

  static Stream<String> unencodedPathTargets() {
    return Stream.of(
        "/api/notifications/{id}",
        "/api/notifications/a|b",
        "/api/notifications/{x|y}?z=1",
        "/api/notifications/a%2F{b}|c");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unencodedPathTargets")
  @DisplayName(
      "SC-GW-002 — accolades et barre verticale dans le chemin relayées telles quelles, comme nginx")
  void bracesAndPipeInPathReachUpstreamUnchanged(String target) {
    RawHttp.Response r = call("GET", target);

    assertThat(r.status()).isEqualTo(200);
    assertThat(UPSTREAM.requests()).extracting(RawUpstream.Request::target).containsExactly(target);
    assertThat(r.bodyText()).isEqualTo(target);
  }

  @Test
  @DisplayName(
      "SC-GW-002 — en-têtes vers l'amont comme nginx : Host d'origine, X-Real-IP, X-Forwarded-For, X-Forwarded-Proto")
  void requestHeadersTowardsUpstreamLikeNginx() {
    RawHttp.Response r =
        call(
            "GET",
            "/api/notifications",
            "Accept: application/json",
            "Cookie: sid=abc",
            "X-Request-Id: req-1");

    assertThat(r.status()).isEqualTo(200);
    RawUpstream.Request seen = UPSTREAM.requests().getFirst();
    assertThat(seen.header("Host")).isEqualTo("taskora.test:" + port);
    assertThat(seen.header("X-Real-IP")).isEqualTo("127.0.0.1");
    assertThat(seen.header("X-Forwarded-For")).isEqualTo("127.0.0.1");
    assertThat(seen.header("X-Forwarded-Proto")).isEqualTo("http");
    assertThat(seen.header("Accept")).isEqualTo("application/json");
    assertThat(seen.header("Cookie")).isEqualTo("sid=abc");
    assertThat(seen.header("X-Request-Id")).isEqualTo("req-1");
    assertThat(seen.header("Authorization")).startsWith("Bearer ");
    assertThat(seen.headerNames())
        .doesNotContain("forwarded", "x-forwarded-host", "x-forwarded-port", "x-forwarded-prefix");
  }

  @Test
  @DisplayName(
      "SC-GW-002 — derrière nginx : X-Real-IP et X-Forwarded-For reçus sont conservés, l'adresse du pair est ajoutée")
  void forwardedChainFromNginxIsPreserved() {
    call(
        "GET",
        "/api/notifications",
        "X-Real-IP: 203.0.113.9",
        "X-Forwarded-For: 203.0.113.9",
        "X-Forwarded-Proto: https");
    RawUpstream.Request seen = UPSTREAM.requests().getFirst();

    assertThat(seen.header("X-Real-IP")).isEqualTo("203.0.113.9");
    assertThat(List.of(seen.header("X-Forwarded-For").split("\\s*,\\s*")))
        .containsExactly("203.0.113.9", "127.0.0.1");
    assertThat(seen.header("X-Forwarded-Proto").toLowerCase(Locale.ROOT)).contains("https");
  }

  @Test
  @DisplayName(
      "SC-GW-002 — corps de requête (binaire, 1 Mio) relayé à l'octet près, Content-Type conservé")
  void requestBodyIsRelayedByteForByte() throws Exception {
    byte[] body = new byte[1 << 20];
    new Random(7).nextBytes(body);

    RawHttp.Response r =
        RawHttp.send(
            port,
            "POST",
            "/api/notifications/digest",
            body,
            FIX.bearer("camille@exemple.fr"),
            "Content-Type: application/octet-stream");

    String expected = HexFormat.of().formatHex(sha256().digest(body));
    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText())
        .contains("\"length\":" + body.length)
        .contains("\"sha256\":\"" + expected + "\"")
        .contains("\"contentType\":\"application/octet-stream\"");
  }

  @Test
  @DisplayName(
      "SC-GW-002 — corps JSON UTF-8 avec CRLF et caractères non ASCII relayé sans ré-encodage")
  void jsonBodyIsNotReencoded() {
    byte[] body = "{\"t\":\"é€\\r\\n\",\"raw\":\"a\r\nb\"}".getBytes(StandardCharsets.UTF_8);

    RawHttp.Response r =
        RawHttp.send(
            port,
            "POST",
            "/api/notifications/digest",
            body,
            FIX.bearer("camille@exemple.fr"),
            "Content-Type: application/json; charset=UTF-8");

    assertThat(r.bodyText())
        .contains("\"sha256\":\"" + HexFormat.of().formatHex(sha256().digest(body)) + "\"")
        .contains("\"contentType\":\"application/json; charset=UTF-8\"");
  }
}
