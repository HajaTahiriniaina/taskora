package com.taskora.gateway.security;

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

/**
 * SC-GW-006 — la cible reçue par l'amont est celle que les gardes (chemin interne, jeton) ont jugée
 * : un « # », un « ? » ou les en-têtes privés de la cible brute envoyés par le client ne peuvent
 * pas en substituer une autre. L'amont est sur socket : il voit la ligne de requête telle
 * qu'écrite.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class JudgedTargetRelayedTest {
  private static final RawUpstream UPSTREAM = new RawUpstream(JudgedTargetRelayedTest::ok);
  private static final GatewayFixture FIX = GatewayFixture.create(allServicesTo(UPSTREAM));

  private static Map<String, String> allServicesTo(RawUpstream upstream) {
    Map<String, String> m = new LinkedHashMap<>();
    GatewayFixture.SERVICES.forEach(k -> m.put(k, upstream.hostPort()));
    return m;
  }

  private static void ok(RawUpstream.Request request, InputStream body, OutputStream out)
      throws IOException {
    RawUpstream.respond(
        out, 200, "OK", List.of("Content-Type: text/plain"), "ok".getBytes(StandardCharsets.UTF_8));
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

  private static List<String> relayedTargets() {
    return UPSTREAM.requests().stream().map(RawUpstream.Request::target).toList();
  }

  /** Cible envoyée par le client, cible jugée (seule attendue chez l'amont). */
  static Stream<Arguments> publicTargetsWithMarkers() {
    return Stream.of(
        Arguments.of("/api/auth/#?/internal/secret%zz", "/api/auth/"),
        Arguments.of("/api/auth/#?/internal/x%zz", "/api/auth/"),
        Arguments.of("/api/auth/x#?/api/boards{", "/api/auth/x"),
        Arguments.of("/api/auth/x#?/api/boards|", "/api/auth/x"),
        Arguments.of("/api/auth/#?/internal/x", "/api/auth/"),
        Arguments.of("/api/auth/#/internal/x", "/api/auth/"),
        Arguments.of("/api/auth/x?a=1#/internal/x", "/api/auth/x?a=1"),
        // « # » après « ? » : partie d'une chaîne de requête relayée brute, chemin inchangé.
        Arguments.of("/api/auth/x?a=%zz#/internal/x", "/api/auth/x?a=%zz#/internal/x"),
        // « %23 » n'est pas un « # » : rien n'est coupé.
        Arguments.of("/api/auth/%23?/internal/x%zz", "/api/auth/%23?/internal/x%zz"),
        Arguments.of("/api/auth/x??/internal/x%zz", "/api/auth/x??/internal/x%zz"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("publicTargetsWithMarkers")
  @DisplayName("SC-GW-006 — « # » et « ? » : l'amont reçoit la cible jugée, sans jeton")
  void upstreamReceivesTheJudgedTarget(String sent, String judged) {
    RawHttp.Response r = RawHttp.send(port, "GET", sent);

    assertThat(r.status()).isEqualTo(200);
    assertThat(relayedTargets()).containsExactly(judged);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refusableFragments")
  @DisplayName("SC-GW-006 — « # » que URI peut refuser : refus, ou rien d'autre que le chemin jugé")
  void refusableFragmentNeverSubstitutesATarget(String sent, String judged) {
    RawHttp.send(port, "GET", sent);

    assertThat(relayedTargets()).allMatch(judged::equals);
  }

  static Stream<Arguments> refusableFragments() {
    return Stream.of(
        Arguments.of("/api/auth/{#?/internal/x%zz", "/api/auth/{"),
        Arguments.of("/api/auth/#/internal/x%zz", "/api/auth/"),
        Arguments.of("/api/auth/x|#?/api/boards{", "/api/auth/x|"));
  }

  @Test
  @DisplayName("SC-GW-006 — route protégée avec « # » : jeton exigé, puis seul le chemin jugé part")
  void protectedRouteWithFragment() {
    String sent = "/api/boards#?/internal/x%zz";

    assertThat(RawHttp.send(port, "GET", sent).status()).isEqualTo(401);
    assertThat(relayedTargets()).isEmpty();

    RawHttp.Response r = RawHttp.send(port, "GET", sent, FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(200);
    assertThat(relayedTargets()).containsExactly("/api/boards");
  }

  /** Cible, valeur forgée de X-Gateway-Raw-Path, valeur forgée de X-Gateway-Raw-Query. */
  static Stream<Arguments> forgedPrivateHeaders() {
    return Stream.of(
        Arguments.of("/api/auth/x", "/internal/secret", "secret=1"),
        Arguments.of("/api/auth/x?a=1", "/api/boards", "/internal/secret%zz"),
        // Valeurs dont la cible sortante est la forme échappée : seule la suppression les écarte.
        Arguments.of("/api/auth/%7Bx%7D", "/api/auth/{x}", "a"),
        Arguments.of("/api/auth/x?a=%25zz", "/api/auth/x", "a=%zz"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("forgedPrivateHeaders")
  @DisplayName(
      "SC-GW-006 — X-Gateway-Raw-Path et X-Gateway-Raw-Query du client : sans effet, jamais relayés")
  void clientPrivateHeadersAreIgnored(String sent, String forgedPath, String forgedQuery) {
    RawHttp.Response r =
        RawHttp.send(
            port,
            "GET",
            sent,
            "X-Gateway-Raw-Path: " + forgedPath,
            "x-gateway-raw-path: " + forgedPath,
            "X-GATEWAY-RAW-QUERY: " + forgedQuery,
            "X-Gateway-Raw-Query: " + forgedQuery);

    assertThat(r.status()).isEqualTo(200);
    assertThat(relayedTargets()).containsExactly(sent);
    assertThat(UPSTREAM.requests().getFirst().headerNames())
        .doesNotContain("x-gateway-raw-path", "x-gateway-raw-query");
  }

  @Test
  @DisplayName(
      "SC-GW-006 — en-têtes privés du client sur une cible mise de côté : la cible reste la sienne")
  void clientPrivateHeadersDoNotOverrideTheGatewayOnes() {
    String sent = "/api/auth/{x}?a=%zz";

    RawHttp.Response r =
        RawHttp.send(
            port,
            "GET",
            sent,
            "X-Gateway-Raw-Path: /internal/secret",
            "X-Gateway-Raw-Query: secret=1");

    assertThat(r.status()).isEqualTo(200);
    assertThat(relayedTargets()).containsExactly(sent);
    assertThat(UPSTREAM.requests().getFirst().headerNames())
        .doesNotContain("x-gateway-raw-path", "x-gateway-raw-query");
  }
}
