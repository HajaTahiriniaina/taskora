package com.taskora.gateway.cors;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.taskora.gateway.cors.CorsAssertions.ANDROID;
import static com.taskora.gateway.cors.CorsAssertions.assertCors;
import static com.taskora.gateway.cors.CorsAssertions.assertPreflight;
import static com.taskora.gateway.cors.CorsAssertions.origin;
import static com.taskora.gateway.cors.CorsAssertions.tokens;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.RawHttp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-MOB-035 (gateway) : la copie d'un tableau va à board-service ; {@code If-None-Match}, {@code
 * ETag}, 304, {@code Cache-Control}, {@code Vary} et {@code Retry-After} traversent, CORS compris.
 */
class BoardSnapshotRelayTest extends AbstractCorsTest {
  private static final String PATH = "/api/boards/12/snapshot";
  private static final String ETAG = "\"q1mVZ3Yw0m3o4m0mJ8m3b0s1l2Kx5cV9aN7tR6uE4hQ\"";

  @Test
  @DisplayName("SC-MOB-035 copie relayée : corps, ETag, Cache-Control et Vary gardés, CORS ajouté")
  void copyIsRelayed() {
    String body = "{\"board\":{},\"cards\":[" + "{\"title\":\"été\"},".repeat(20_000) + "{}]}";
    stub(
        "BOARD",
        PATH,
        answer(200)
            .withHeader("Content-Type", "application/json")
            .withHeader("ETag", ETAG)
            .withHeader("Cache-Control", "private, no-cache")
            .withHeader("Vary", "Authorization")
            .withBody(body));

    RawHttp.Response r = RawHttp.send(port, "GET", PATH, origin(ANDROID), auth());

    assertThat(r.status()).isEqualTo(200);
    assertThat(r.bodyText()).isEqualTo(body);
    assertThat(r.headers("ETag")).containsExactly(ETAG);
    assertThat(r.headers("Cache-Control")).containsExactly("private, no-cache");
    assertThat(tokens(r, "Vary")).contains("authorization");
    assertCors(r, ANDROID);
  }

  @ParameterizedTest(name = "If-None-Match: {0}")
  @ValueSource(strings = {ETAG, "W/" + ETAG, "\"a\", W/" + ETAG, "*"})
  @DisplayName("SC-MOB-035 If-None-Match arrive tel quel à board ; 304 sans corps, CORS compris")
  void conditionalRequestIsRelayed(String condition) {
    stub(
        "BOARD",
        PATH,
        answer(304)
            .withHeader("ETag", ETAG)
            .withHeader("Cache-Control", "private, no-cache")
            .withHeader("Vary", "Authorization"));

    RawHttp.Response r =
        RawHttp.send(port, "GET", PATH, origin(ANDROID), auth(), "If-None-Match: " + condition);

    assertThat(r.status()).isEqualTo(304);
    assertThat(r.body()).isEmpty();
    assertThat(r.headers("ETag")).containsExactly(ETAG);
    assertThat(r.headers("Cache-Control")).containsExactly("private, no-cache");
    assertCors(r, ANDROID);
    FIX.server("BOARD")
        .verify(
            1,
            getRequestedFor(urlPathEqualTo(PATH)).withHeader("If-None-Match", equalTo(condition)));
  }

  @Test
  @DisplayName("SC-MOB-035 503 de board : Retry-After et message gardés, CORS compris")
  void busyIsRelayed() {
    String body = "{\"error\":\"Trop de copies en cours, réessayez.\"}";
    stub("BOARD", PATH, answer(503).withHeader("Retry-After", "5").withBody(body));

    RawHttp.Response r = RawHttp.send(port, "GET", PATH, origin(ANDROID), auth());

    assertThat(r.status()).isEqualTo(503);
    assertThat(r.bodyText()).isEqualTo(body);
    assertThat(r.headers("Retry-After")).containsExactly("5");
    assertCors(r, ANDROID);
  }

  @Test
  @DisplayName("SC-MOB-035 pré-contrôle d'une demande avec Authorization et If-None-Match")
  void preflight() {
    RawHttp.Response r =
        RawHttp.send(
            port,
            "OPTIONS",
            PATH,
            origin(ANDROID),
            "Access-Control-Request-Method: GET",
            "Access-Control-Request-Headers: authorization, if-none-match");

    assertPreflight(r, ANDROID);
  }
}
