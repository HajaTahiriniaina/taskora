package com.taskora.gateway.security;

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
 * SC-GW-029, volet gateway seule des écarts nommés (GD-1, GD-3, GD-4). La comparaison avec et sans
 * gateway (miroir compat) reste à écrire quand la pile jetable existe.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayNamedGapsTest {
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

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({"GET, /api/route-inconnue", "PUT, /api/me", "POST, /api/notifications/inconnue"})
  @DisplayName("SC-GW-029 / GD-1 — sans jeton, route inconnue ou méthode non servie : 401")
  void gd1AnonymousGets401(String method, String path) {
    assertThat(RawHttp.send(port, method, path).status()).isEqualTo(401);
    assertThat(FIX.totalHits()).isZero();
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"\\", "^", "\"", "<", ">", "`"})
  @DisplayName("SC-GW-029 / GD-3 — caractère refusé dans le chemin : 400, rien n'est relayé")
  void gd3RejectedCharacters(String character) {
    RawHttp.Response r =
        RawHttp.send(
            port, "GET", "/api/boards/a" + character + "b", FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(400);
    assertThat(FIX.totalHits()).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"//api/boards", "/x/../api/boards"})
  @DisplayName("SC-GW-029 / GD-4 — chemin brut hors /api/ : 404, rien n'est relayé")
  void gd4RawPathOutsideApi(String path) {
    RawHttp.Response r = RawHttp.send(port, "GET", path, FIX.bearer("camille@exemple.fr"));

    assertThat(r.status()).isEqualTo(404);
    assertThat(FIX.totalHits()).isZero();
  }
}
