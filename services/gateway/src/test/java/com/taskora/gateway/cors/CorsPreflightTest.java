package com.taskora.gateway.cors;

import static com.taskora.gateway.cors.CorsAssertions.ALLOWED;
import static com.taskora.gateway.cors.CorsAssertions.assertCors;
import static com.taskora.gateway.cors.CorsAssertions.assertPreflight;
import static com.taskora.gateway.cors.CorsAssertions.origin;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.support.LoginProbe;
import com.taskora.gateway.support.RawHttp;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-MOB-001 : pré-contrôle des origines de l'application mobile. */
class CorsPreflightTest extends AbstractCorsTest {
  private static final List<String> PATHS =
      List.of(
          "/api/me",
          "/api/boards",
          "/api/attachments/1/content",
          "/api/notifications",
          "/api/import/trello",
          "/api/auth/login",
          "/api/inconnu",
          "/api/internal/x");

  static Stream<Arguments> preflights() {
    return ALLOWED.stream().flatMap(o -> PATHS.stream().map(p -> Arguments.of(o, p)));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("preflights")
  @DisplayName("SC-MOB-001 pré-contrôle sans jeton : 204 de la gateway, aucun service appelé")
  void preflightIsAnsweredByTheGateway(String allowed, String path) {
    RawHttp.Response r =
        RawHttp.send(
            port,
            "OPTIONS",
            path,
            origin(allowed),
            "Access-Control-Request-Method: PATCH",
            "Access-Control-Request-Headers: authorization,if-match");

    assertPreflight(r, allowed);
    assertThat(FIX.totalHits()).as("appels aux services").isZero();
  }

  @ParameterizedTest
  @FieldSource("com.taskora.gateway.cors.CorsAssertions#ALLOWED")
  @DisplayName("SC-MOB-001 des pré-contrôles nombreux ne consomment pas la limite de connexion")
  void preflightsDoNotCountAsLoginAttempts(String allowed) {
    for (int i = 0; i < 25; i++) {
      assertPreflight(
          RawHttp.send(
              port,
              "OPTIONS",
              "/api/auth/login",
              origin(allowed),
              "Access-Control-Request-Method: POST"),
          allowed);
    }
    assertThat(FIX.totalHits()).isZero();

    LoginProbe.identityAnswers(FIX, 401);
    byte[] body = LoginProbe.credentials("precontrole-" + allowed.charAt(0) + "@example.test");
    for (int i = 0; i < 10; i++) {
      assertThat(LoginProbe.login(port, body, origin(allowed)).status()).isEqualTo(401);
    }
    assertThat(LoginProbe.login(port, body, origin(allowed)).status()).isEqualTo(429);
  }

  @ParameterizedTest
  @FieldSource("com.taskora.gateway.cors.CorsAssertions#ALLOWED")
  @DisplayName(
      "SC-MOB-001, SC-MOB-002 OPTIONS sans Access-Control-Request-Method : pas un pré-contrôle,"
          + " 401 sans jeton, relayé avec jeton, en-têtes CORS")
  void plainOptionsKeepsItsBehaviour(String allowed) {
    RawHttp.Response anonymous = RawHttp.send(port, "OPTIONS", "/api/boards", origin(allowed));
    assertThat(anonymous.status()).isEqualTo(401);
    assertThat(FIX.totalHits()).isZero();
    assertCors(anonymous, allowed);

    RawHttp.Response relayed =
        RawHttp.send(port, "OPTIONS", "/api/boards", origin(allowed), auth());
    assertThat(relayed.status()).isEqualTo(200);
    assertThat(relayed.bodyText()).isEqualTo("BOARD");
    assertThat(FIX.totalHits()).isEqualTo(1);
    assertCors(relayed, allowed);
  }
}
