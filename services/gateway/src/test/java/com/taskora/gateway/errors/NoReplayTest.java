package com.taskora.gateway.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RecordingUpstream;
import com.taskora.gateway.support.RecordingUpstream.Mode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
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
 * SC-GW-021 (G-ADR-13) — une requête, une exécution : l'amont qui coupe après avoir reçu une
 * écriture ne la reçoit jamais deux fois, et aucune connexion n'est réutilisée.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NoReplayTest {
  private static final RecordingUpstream UPSTREAM = new RecordingUpstream();
  private static final GatewayFixture FIX = GatewayFixture.create(UPSTREAM.allServices(), "30s");
  private static final int ROUNDS = 5;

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
    UPSTREAM.reset();
  }

  private RawHttp.Response send(String method, String path, byte[] body) {
    return RawHttp.send(port, method, path, body, FIX.bearer("camille@exemple.fr"));
  }

  static Stream<Arguments> cuts() {
    byte[] json = "{\"title\":\"x\"}".getBytes(StandardCharsets.UTF_8);
    return Stream.of(Mode.CLOSE_AFTER_REQUEST, Mode.RESET_AFTER_REQUEST, Mode.RESET_AFTER_HEADERS)
        .flatMap(mode ->
            Stream.of(
                Arguments.of(mode, "POST", "/api/boards", json),
                Arguments.of(mode, "POST", "/api/cards/1/archive", new byte[0]),
                Arguments.of(mode, "PATCH", "/api/cards/1", json),
                Arguments.of(mode, "DELETE", "/api/cards/1", null)));
  }

  @ParameterizedTest(name = "{0} {1} {2}")
  @MethodSource("cuts")
  @DisplayName(
      "SC-GW-021 — l'amont coupe après la requête : l'écriture est reçue UNE fois et donne 502")
  void cutWriteIsReceivedOnce(Mode mode, String method, String path, byte[] body) {
    for (int round = 1; round <= ROUNDS; round++) {
      UPSTREAM.reset();
      // Une requête réussie d'abord : une connexion réutilisable existe, s'il y en a.
      assertThat(send("GET", "/api/boards", null).status()).isEqualTo(200);
      UPSTREAM.mode(mode);

      RawHttp.Response response = send(method, path, body);

      assertThat(response.status()).as("tour " + round).isEqualTo(502);
      await()
          .during(Duration.ofMillis(300))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() ->
              assertThat(UPSTREAM.exchanges())
                  .filteredOn(e -> method.equals(e.method()))
                  .as(UPSTREAM.describe().toString())
                  .hasSize(1));
    }
  }

  @Test
  @DisplayName("SC-GW-021 / G-ADR-13 — une connexion vers l'amont par requête, sans réutilisation")
  void oneConnectionPerRequest() {
    for (int i = 0; i < 6; i++) {
      assertThat(send(i % 2 == 0 ? "GET" : "POST", "/api/boards", null).status()).isEqualTo(200);
    }

    List<Integer> used =
        UPSTREAM.exchanges().stream().map(RecordingUpstream.Exchange::connection).toList();
    assertThat(used).hasSize(6).doesNotHaveDuplicates();
  }

  @Test
  @DisplayName(
      "SC-GW-021 — un amont qui ferme ses connexions inactives : aucune requête n'échoue, aucune n'est doublée")
  void upstreamClosingIdleConnectionsBreaksNothing() {
    UPSTREAM.mode(Mode.RESPOND_THEN_CLOSE);

    for (int i = 0; i < 40; i++) {
      assertThat(send("POST", "/api/boards", new byte[] {'{', '}'}).status())
          .as("requête " + i)
          .isEqualTo(200);
    }

    assertThat(UPSTREAM.exchanges()).hasSize(40);
  }
}
