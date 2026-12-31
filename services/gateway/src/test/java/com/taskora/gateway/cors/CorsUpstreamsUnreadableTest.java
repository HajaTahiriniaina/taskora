package com.taskora.gateway.cors;

import static com.taskora.gateway.cors.CorsAssertions.assertCors;
import static com.taskora.gateway.cors.CorsAssertions.assertNoCors;
import static com.taskora.gateway.cors.CorsAssertions.assertPreflight;
import static com.taskora.gateway.cors.CorsAssertions.assertSame;
import static com.taskora.gateway.cors.CorsAssertions.origin;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.GatewayAnswers;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-MOB-001 à 003 tant que le fichier d'amonts n'a jamais été lu. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CorsUpstreamsUnreadableTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.deleteUpstreamsFile();
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @ParameterizedTest
  @FieldSource("com.taskora.gateway.cors.CorsAssertions#ALLOWED")
  @DisplayName("SC-MOB-001 fichier d'amonts illisible : le pré-contrôle répond toujours 204")
  void preflightStillAnswered(String allowed) {
    assertPreflight(
        RawHttp.send(
            port, "OPTIONS", "/api/boards", origin(allowed), "Access-Control-Request-Method: GET"),
        allowed);
  }

  @ParameterizedTest
  @FieldSource("com.taskora.gateway.cors.CorsAssertions#ALLOWED")
  @DisplayName("SC-MOB-002 fichier d'amonts illisible : 503 avec les en-têtes CORS")
  void unavailableCarriesCors(String allowed) {
    RawHttp.Response r = RawHttp.send(port, "GET", "/api/boards", origin(allowed));

    assertThat(r.status()).isEqualTo(503);
    assertThat(r.bodyText()).isEqualTo(GatewayAnswers.UNAVAILABLE);
    assertCors(r, allowed);
  }

  @ParameterizedTest
  @FieldSource("UNKNOWN")
  @DisplayName("SC-MOB-003 fichier d'amonts illisible, origine hors liste : 503 inchangé")
  void unavailableUnchangedForUnknownOrigin(String unknown) {
    RawHttp.Response reference = RawHttp.send(port, "GET", "/api/boards");
    String[][] requests = {{"GET"}, {"OPTIONS", "Access-Control-Request-Method: GET"}};

    for (String[] request : requests) {
      RawHttp.Response r =
          request.length == 1
              ? RawHttp.send(port, request[0], "/api/boards", origin(unknown))
              : RawHttp.send(port, request[0], "/api/boards", origin(unknown), request[1]);

      assertThat(r.status()).isEqualTo(503);
      assertSame(r, reference);
      assertNoCors(r);
    }
  }

  static final String[] UNKNOWN = {
    "http://localhost", "https://localhost:8443", "https://localhost.exemple.com", "null"
  };
}
