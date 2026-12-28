package com.taskora.gateway.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-002, SC-GW-029 (revue B1) — le 401 émis par la gateway porte {@code X-Content-Type-Options:
 * nosniff}, comme le service sans gateway ; une réponse relayée garde les en-têtes de l'amont, sans
 * ajout ni doublon.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UnauthorizedNosniffTest {
  private static final String HEADER = "X-Content-Type-Options";
  private static final GatewayFixture FIX = GatewayFixture.shared();

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
  }

  private void assertOneNosniff(RawHttp.Response r) {
    assertThat(r.status()).isEqualTo(401);
    assertThat(r.headers(HEADER)).containsExactly("nosniff");
    assertThat(FIX.totalHits()).isZero();
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "GET, /api/boards",
    "GET, /api/me",
    "GET, /api/notifications",
    "POST, /api/import/trello",
    "GET, /api/attachments/1/content",
    "PUT, /api/boards",
    "POST, /api/cards/1/archive",
    "GET, /api/route-inconnue"
  })
  @DisplayName("SC-GW-002 SC-GW-029 — 401 sans jeton : nosniff, une seule fois")
  void missingTokenCarriesNosniffOnce(String method, String path) {
    assertOneNosniff(RawHttp.send(port, method, path));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"illisible", "expiré", "signature fausse"})
  @DisplayName("SC-GW-002 SC-GW-029 — 401 jeton refusé : nosniff, une seule fois")
  void rejectedTokenCarriesNosniffOnce(String kind) {
    String token =
        switch (kind) {
          case "expiré" -> FIX.tokens.expired("camille@exemple.fr");
          case "signature fausse" -> FIX.tokens.badSignature("camille@exemple.fr");
          default -> "abc.def.ghi";
        };

    assertOneNosniff(RawHttp.send(port, "GET", "/api/boards/1", "Authorization: Bearer " + token));
  }

  private RawHttp.Response relayed(int status, boolean withHeader) {
    var response = aResponse().withStatus(status).withBody("amont");
    FIX.server("BOARD_T1_UPSTREAM")
        .stubFor(
            any(anyUrl())
                .atPriority(1)
                .willReturn(withHeader ? response.withHeader(HEADER, "nosniff") : response));
    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", FIX.bearer("camille@exemple.fr"));
    assertThat(r.status()).isEqualTo(status);
    assertThat(FIX.totalHits()).isEqualTo(1);
    return r;
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {200, 401, 404})
  @DisplayName("SC-GW-002 — réponse relayée avec nosniff : pas de doublon")
  void relayedNosniffIsNotDuplicated(int status) {
    assertThat(relayed(status, true).headers(HEADER)).containsExactly("nosniff");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {200, 401})
  @DisplayName("SC-GW-002 — réponse relayée sans nosniff : la gateway n'en ajoute pas")
  void relayedResponseWithoutNosniffStaysWithout(int status) {
    assertThat(relayed(status, false).headers(HEADER)).isEmpty();
  }
}
