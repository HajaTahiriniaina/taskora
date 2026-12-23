package com.taskora.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.stream.Stream;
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
 * SC-GW-003 — 401 Lexik à la gateway, SANS appel à l'amont, mêmes octets et mêmes en-têtes que
 * identity-service (table SC-IDENT-010). Le jeton est examiné sur toute route protégée de /api/.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayJwtFilterTest {
  private static final GatewayFixture FIX = GatewayFixture.shared();
  private static final String NOT_FOUND = "{\"code\":401,\"message\":\"JWT Token not found\"}";
  private static final String INVALID = "{\"code\":401,\"message\":\"Invalid JWT Token\"}";
  private static final String EXPIRED = "{\"code\":401,\"message\":\"Expired JWT Token\"}";
  private static final String U = "camille@exemple.fr";

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private void assertLexik401(RawHttp.Response r, String expectedBody) {
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.body()).isEqualTo(expectedBody.getBytes(StandardCharsets.UTF_8));
    assertThat(r.header("Content-Type")).isEqualTo("application/json");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.headers("Content-Type")).hasSize(1);
    assertThat(r.hasHeader("Access-Control-Allow-Origin")).isFalse();
    assertThat(FIX.totalHits()).as("aucun appel à un amont").isZero();
  }

  private static Arguments row(String label, Function<GatewayFixture, String> header, String body) {
    return Arguments.of(label, header, body);
  }

  static Stream<Arguments> rejected() {
    return Stream.of(
        row("en-tête absent", f -> null, NOT_FOUND),
        row("en-tête vide", f -> "Authorization:", NOT_FOUND),
        row("Bearer seul", f -> "Authorization: Bearer", NOT_FOUND),
        row("schéma Basic", f -> "Authorization: Basic YWxhZGRpbg==", NOT_FOUND),
        row("Bearer avec deux espaces", f -> "Authorization: Bearer  abc", NOT_FOUND),
        row("Bearer avec deux jetons", f -> "Authorization: Bearer a b", NOT_FOUND),
        row("jeton illisible", f -> "Authorization: Bearer pas-un-jeton", INVALID),
        row("3 parties non base64", f -> "Authorization: Bearer a.b.c", INVALID),
        row("signature altérée", f -> "Authorization: Bearer " + f.tokens.badSignature(U), INVALID),
        row("alg none", f -> "Authorization: Bearer " + f.tokens.algNone(U), INVALID),
        row(
            "HS256 signé avec la clé publique",
            f -> "Authorization: Bearer " + f.tokens.hs256WithPublicKey(U),
            INVALID),
        row("autre clé", f -> "Authorization: Bearer " + f.tokens.signedByOtherKey(U), INVALID),
        row("RS512", f -> "Authorization: Bearer " + f.tokens.rs512(U), INVALID),
        row("exp absent", f -> "Authorization: Bearer " + f.tokens.withoutExp(U), INVALID),
        row("iat futur", f -> "Authorization: Bearer " + f.tokens.futureIat(U), INVALID),
        row("expiré", f -> "Authorization: Bearer " + f.tokens.expired(U), EXPIRED),
        row(
            "expiré ET signature fausse",
            f -> "Authorization: Bearer " + f.tokens.expiredWithBadSignature(U),
            EXPIRED));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("rejected")
  @DisplayName(
      "SC-GW-003 — jeton refusé : 401 Lexik, mêmes octets qu'identity, aucun appel à l'amont")
  void rejectedTokenGivesLexik401WithoutUpstreamCall(
      String label, Function<GatewayFixture, String> header, String expectedBody) {
    String line = header.apply(FIX);

    RawHttp.Response r =
        line == null
            ? RawHttp.send(port, "GET", "/api/boards")
            : RawHttp.send(port, "GET", "/api/boards", line);

    assertLexik401(r, expectedBody);
  }

  static Stream<String> protectedRoutes() {
    return Stream.of(
        "/api/me",
        "/api/boards",
        "/api/boards/1/lists",
        "/api/cards/1",
        "/api/cards/1/comments",
        "/api/trash/cards/1",
        "/api/attachments/1/content",
        "/api/cards/1/attachments",
        "/api/notifications",
        "/api/push/devices",
        "/api/import/trello",
        "/api/boards/1/trello-files/x",
        "/api/une-route-inconnue",
        "/api/");
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("protectedRoutes")
  @DisplayName(
      "SC-GW-003 — toute famille de routes (y compris l'amont par défaut) refuse l'absence de jeton")
  void everyFamilyRequiresAToken(String route) {
    RawHttp.Response r = RawHttp.send(port, "GET", route);

    assertLexik401(r, NOT_FOUND);
  }

  @ParameterizedTest(name = "{0}")
  @org.junit.jupiter.params.provider.ValueSource(
      strings = {"POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"})
  @DisplayName("SC-GW-003 — toutes les méthodes sont filtrées, OPTIONS compris (comme Symfony)")
  void everyMethodIsFiltered(String method) {
    RawHttp.Response r = RawHttp.send(port, method, "/api/boards");

    assertThat(r.status()).isEqualTo(401);
    assertThat(r.header("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.header("Cache-Control")).isEqualTo("no-cache, private");
    if (!"HEAD".equals(method)) {
      assertThat(r.bodyText()).isEqualTo(NOT_FOUND);
    }
    assertThat(FIX.totalHits()).isZero();
  }

  @Test
  @DisplayName("SC-GW-003 — un jeton valable est relayé à l'amont (avec son en-tête Authorization)")
  void validTokenReachesTheUpstream() {
    // Utilisateur propre à ce test : Jetty (WireMock) met les en-têtes en cache par connexion sans
    // tenir compte de la casse, et rendrait le « bearer » d'un autre test portant le même jeton.
    String token = FIX.tokens.valid("louise@exemple.fr");

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", "Authorization: Bearer " + token);

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText()).isEqualTo("BOARD_T1_UPSTREAM");
    assertThat(FIX.server("BOARD_T1_UPSTREAM").getAllServeEvents())
        .singleElement()
        .satisfies(e ->
            assertThat(e.getRequest().getHeader("Authorization")).isEqualTo("Bearer " + token));
  }

  @Test
  @DisplayName("SC-GW-003 — « bearer » en minuscules est accepté (casse ignorée, comme Lexik)")
  void schemeCaseIsIgnored() {
    RawHttp.Response r =
        RawHttp.send(port, "GET", "/api/boards", "Authorization: bearer " + FIX.tokens.valid(U));

    assertThat(r.status()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-GW-003 — jeton sans username : accepté par la gateway, le service le refuse avec son propre message")
  void tokenWithoutUsernameIsLeftToTheService() {
    RawHttp.Response r =
        RawHttp.send(
            port, "GET", "/api/boards", "Authorization: Bearer " + FIX.tokens.withoutUsername());

    assertThat(r.status()).isEqualTo(200);
    assertThat(FIX.totalHits()).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-GW-003 — le jeton n'est cherché que dans Authorization (ni requête, ni cookie)")
  void tokenInQueryOrCookieIsIgnored() {
    String token = FIX.tokens.valid(U);

    RawHttp.Response inQuery = RawHttp.send(port, "GET", "/api/boards?access_token=" + token);
    RawHttp.Response inCookie = RawHttp.send(port, "GET", "/api/boards", "Cookie: BEARER=" + token);

    assertLexik401(inQuery, NOT_FOUND);
    assertLexik401(inCookie, NOT_FOUND);
  }
}
