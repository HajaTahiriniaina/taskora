package com.taskora.gateway.cors;

import static com.taskora.gateway.cors.CorsAssertions.ALLOWED;
import static com.taskora.gateway.cors.CorsAssertions.ANDROID;
import static com.taskora.gateway.cors.CorsAssertions.IOS;
import static com.taskora.gateway.cors.CorsAssertions.assertCors;
import static com.taskora.gateway.cors.CorsAssertions.origin;
import static com.taskora.gateway.cors.CorsAssertions.tokens;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayAnswers;
import com.taskora.gateway.support.RawHttp;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-MOB-002 : toute réponse à une origine de la liste porte les en-têtes CORS. */
class CorsResponseHeadersTest extends AbstractCorsTest {

  @ParameterizedTest(name = "{0} relayé {1}")
  @CsvSource({
    "https://localhost, 200",
    "capacitor://localhost, 201",
    "https://localhost, 304",
    "capacitor://localhost, 409",
    "https://localhost, 422",
    "capacitor://localhost, 500",
    "https://localhost, 503"
  })
  @DisplayName(
      "SC-MOB-002 réponse relayée : CORS ajouté, statut, corps, ETag et Retry-After gardés")
  void relayedResponses(String allowed, int status) {
    String body = status == 304 ? "" : "amont " + status;
    stub(
        "BOARD",
        "/api/boards",
        answer(status).withHeader("ETag", "\"v7\"").withHeader("Retry-After", "7").withBody(body));

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", origin(allowed), auth());

    assertThat(r.status()).isEqualTo(status);
    assertThat(r.bodyText()).isEqualTo(body);
    assertThat(r.headers("ETag")).containsExactly("\"v7\"");
    assertThat(r.headers("Retry-After")).containsExactly("7");
    assertCors(r, allowed);
  }

  static Stream<Arguments> ownResponses() {
    return ALLOWED.stream()
        .flatMap(o ->
            Stream.of(
                Arguments.of(o, "/api/me", false, 401),
                Arguments.of(o, "/api/health", false, 200),
                Arguments.of(o, "/api/inconnu", true, 404),
                Arguments.of(o, "/api/internal/x", true, 404),
                Arguments.of(o, "/api/import/trello", true, 502),
                Arguments.of(o, "/api/notifications", true, 504)));
  }

  @ParameterizedTest(name = "{0} {1} -> {3}")
  @MethodSource("ownResponses")
  @DisplayName("SC-MOB-002 réponse émise par la gateway (401, 200, 404, 502, 504)")
  void gatewayResponses(String allowed, String path, boolean authenticated, int status) {
    stub("NOTIFICATION", "/api/notifications", answer(200).withFixedDelay(3000));

    RawHttp.Response r =
        authenticated
            ? RawHttp.send(port, "GET", path, origin(allowed), auth())
            : RawHttp.send(port, "GET", path, origin(allowed));

    assertThat(r.status()).isEqualTo(status);
    if (status == 404) {
      assertThat(r.bodyText()).isEqualTo(GatewayAnswers.NOT_FOUND);
    } else if (status >= 500) {
      assertThat(r.bodyText()).isEqualTo(GatewayAnswers.UNAVAILABLE);
    }
    assertCors(r, allowed);
  }

  @ParameterizedTest
  @FieldSource("com.taskora.gateway.cors.CorsAssertions#ALLOWED")
  @DisplayName("SC-MOB-002 429 de la limite de connexion : CORS et Retry-After")
  void loginLimitRefusal(String allowed) {
    RawHttp.Response r =
        tooManyLogins("limite-" + allowed.charAt(0) + "@example.test", origin(allowed));

    assertThat(r.status()).isEqualTo(429);
    assertThat(r.headers("Retry-After")).hasSize(1);
    assertCors(r, allowed);
  }

  @ParameterizedTest
  @FieldSource("com.taskora.gateway.cors.CorsAssertions#ALLOWED")
  @DisplayName("SC-MOB-002 400 de cadrage sur un corps chunked invalide : CORS")
  void framingRefusal(String allowed) {
    RawHttp.Response r = malformedPost(origin(allowed));

    assertThat(r.status()).isEqualTo(400);
    assertThat(r.body()).isEmpty();
    assertCors(r, allowed);
  }

  static List<List<String>> serviceCorsHeaders() {
    return List.of(
        List.of("https://autre.example.test"),
        List.of("*"),
        List.of(ANDROID, IOS),
        List.of("*", "*"));
  }

  @ParameterizedTest(name = "ACAO du service {0}")
  @MethodSource("serviceCorsHeaders")
  @DisplayName("SC-MOB-002 les en-têtes CORS du service sont remplacés par ceux de la gateway")
  void serviceCorsHeadersAreReplaced(List<String> fromService) {
    stub(
        "BOARD",
        "/api/boards",
        answer(200)
            .withHeader("Access-Control-Allow-Origin", fromService.toArray(String[]::new))
            .withHeader("Access-Control-Allow-Credentials", "true")
            .withHeader("Access-Control-Expose-Headers", "X-Interne")
            .withBody("corps"));

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", origin(ANDROID), auth());

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText()).isEqualTo("corps");
    assertCors(r, ANDROID);
  }

  @ParameterizedTest(name = "Vary du service : {0}")
  @CsvSource(
      delimiter = '|',
      value = {"Accept-Encoding", "Origin", "Accept-Encoding, Origin", "origin"})
  @DisplayName("SC-MOB-002 le Vary du service est gardé et Origin n'est pas doublé")
  void serviceVaryIsKept(String vary) {
    stub("BOARD", "/api/boards", answer(200).withHeader("Vary", vary));

    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", origin(ANDROID), auth());

    assertCors(r, ANDROID);
    if (vary.startsWith("Accept-Encoding")) {
      assertThat(tokens(r, "Vary")).contains("accept-encoding");
    }
  }

  @Test
  @DisplayName("SC-MOB-002 HEAD relayé : CORS")
  void headIsCovered() {
    RawHttp.Response r = RawHttp.send(port, "HEAD", "/api/boards", origin(IOS), auth());

    assertThat(r.status()).isEqualTo(200);
    assertCors(r, IOS);
  }
}
