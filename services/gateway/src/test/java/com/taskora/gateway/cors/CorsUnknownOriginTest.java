package com.taskora.gateway.cors;

import static com.taskora.gateway.cors.CorsAssertions.assertNoCors;
import static com.taskora.gateway.cors.CorsAssertions.assertSame;
import static com.taskora.gateway.cors.CorsAssertions.origin;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.RawHttp;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-MOB-003 : une origine hors liste ne change rien à la réponse. */
class CorsUnknownOriginTest extends AbstractCorsTest {

  /** Lignes {@code Origin} d'une requête. */
  record Origins(List<String> values) {
    static Origins of(String... values) {
      return new Origins(List.of(values));
    }

    String[] with(String... more) {
      return Stream.concat(values.stream().map(CorsAssertions::origin), Stream.of(more))
          .toArray(String[]::new);
    }
  }

  static Stream<Origins> unknownOrigins() {
    return Stream.of(
        Origins.of("http://localhost"),
        Origins.of("https://localhost:8443"),
        Origins.of("https://localhost.exemple.com"),
        Origins.of("null"),
        Origins.of("HTTPS://LOCALHOST"),
        Origins.of("https://localhost/"),
        Origins.of("https://localhost", "https://localhost"),
        Origins.of("https://localhost", "capacitor://localhost"),
        Origins.of("https://autre.example.test", "https://localhost"));
  }

  static Stream<Arguments> calls() {
    return unknownOrigins()
        .flatMap(o ->
            Stream.of(
                Arguments.of(o, "/api/boards", true, 200),
                Arguments.of(o, "/api/me", false, 401),
                Arguments.of(o, "/api/inconnu", true, 404)));
  }

  @ParameterizedTest(name = "{0} {1} -> {3}")
  @MethodSource("calls")
  @DisplayName("SC-MOB-003 origine hors liste : même réponse que sans Origin, sans en-tête CORS")
  void sameAsWithoutOrigin(Origins origins, String path, boolean authenticated, int status) {
    String[] extra = authenticated ? new String[] {auth()} : new String[0];
    RawHttp.Response reference = RawHttp.send(port, "GET", path, extra);

    RawHttp.Response r = RawHttp.send(port, "GET", path, origins.with(extra));

    assertThat(r.status()).isEqualTo(status);
    assertSame(r, reference);
    assertNoCors(r);
  }

  @ParameterizedTest
  @MethodSource("unknownOrigins")
  @DisplayName("SC-MOB-003 origine hors liste : 429 identique, sans en-tête CORS")
  void sameLoginLimitRefusal(Origins origins) {
    String email = "hors-liste-" + Math.abs(origins.hashCode()) + "@example.test";
    RawHttp.Response reference = tooManyLogins(email);

    RawHttp.Response r = tooManyLogins(email, origins.with());

    assertThat(r.status()).isEqualTo(429);
    assertSame(r, reference);
    assertNoCors(r);
  }

  @ParameterizedTest
  @MethodSource("unknownOrigins")
  @DisplayName("SC-MOB-003 origine hors liste : 400 de cadrage sans en-tête CORS")
  void sameFramingRefusal(Origins origins) {
    RawHttp.Response reference = malformedPost();

    RawHttp.Response r = malformedPost(origins.with());

    assertThat(r.status()).isEqualTo(400);
    assertSame(r, reference);
    assertNoCors(r);
  }

  /**
   * Comportement constaté avant le CORS mobile : sans jeton, 401 sur une route protégée ; sinon
   * Spring répond lui-même à un pré-contrôle sur un chemin routé (200 vide, sans relais) et la
   * gateway rend son 404 sur une route sans service.
   */
  @ParameterizedTest
  @MethodSource("unknownOrigins")
  @DisplayName("SC-MOB-003 pré-contrôle hors liste : comportement d'avant le CORS mobile")
  void preflightOfUnknownOriginIsUnchanged(Origins origins) {
    String method = "Access-Control-Request-Method: PATCH";

    assertPreflightAsBefore(401, "/api/boards", origins.with(method));
    assertPreflightAsBefore(200, "/api/boards", origins.with(method, auth()));
    assertPreflightAsBefore(200, "/api/auth/login", origins.with(method));
    assertPreflightAsBefore(404, "/api/inconnu", origins.with(method, auth()));
    assertThat(FIX.totalHits()).as("appels aux services").isZero();
  }

  private void assertPreflightAsBefore(int status, String path, String... headerLines) {
    RawHttp.Response r = RawHttp.send(port, "OPTIONS", path, headerLines);
    assertThat(r.status()).as(path).isEqualTo(status);
    if (status == 200) {
      assertThat(r.body()).as(path).isEmpty();
    }
    assertNoCors(r);
  }

  @Test
  @DisplayName("SC-MOB-003 hors /api : aucun en-tête CORS, pré-contrôle compris")
  void noCorsOutsideApi() {
    for (String allowed : CorsAssertions.ALLOWED) {
      RawHttp.Response get = RawHttp.send(port, "GET", "/internal/x", origin(allowed));
      assertThat(get.status()).isEqualTo(404);
      assertNoCors(get);

      // Constaté avant le CORS mobile : Spring répond lui-même 200, vide, à ce pré-contrôle.
      assertPreflightAsBefore(
          200, "/internal/x", origin(allowed), "Access-Control-Request-Method: GET");
    }
    assertThat(FIX.totalHits()).isZero();
  }
}
