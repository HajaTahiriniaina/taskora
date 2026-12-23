package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.GatewayApplication;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-GW-019 — décision du 23/12 après la revue : une valeur d'amont hors format à la PREMIÈRE
 * lecture vaut un fichier illisible (503), jamais {@code api:80}.
 */
class UpstreamsFileInvalidAtStartupTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final String ERROR = "{\"error\":\"Erreur interne du serveur.\"}";

  @TempDir Path dir;

  @ParameterizedTest(name = "{0} = [{1}]")
  @CsvSource({
    "BOARD_T1_UPSTREAM, Board:8080",
    "BOARD_T1_UPSTREAM, board",
    "IDENTITY_UPSTREAM, http://identity:8080",
    "IMPORT_T1_UPSTREAM, import_service:8080",
    "ATTACHMENT_T4_UPSTREAM, ''"
  })
  @DisplayName(
      "SC-GW-019 — amont hors format à la première lecture : santé et /api/** en 503, aucun amont appelé, UP une fois corrigé")
  void invalidValueOnFirstReadServesNothing(String key, String value) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, FIX.upstreamsContent(Map.of(key, value)));
    FIX.resetAll();

    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(GatewayApplication.class)
            .web(WebApplicationType.REACTIVE)
            // En arguments : des « properties » seraient écrasées par application.yml (port 8080).
            .run(
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--GATEWAY_UPSTREAMS_FILE=" + file,
                "--GATEWAY_UPSTREAMS_POLL=100ms",
                "--JWT_PUBLIC_KEY_PATH=" + FIX.publicKeyFile)) {
      int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
      String bearer = FIX.bearer("camille@exemple.fr");

      assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(503);
      for (String call :
          new String[] {
            "GET /api/boards", "GET /api/me", "POST /api/auth/login", "GET /api/inconnu"
          }) {
        String[] p = call.split(" ");
        RawHttp.Response r = RawHttp.send(port, p[0], p[1], bearer);
        assertThat(r.status()).as(call).isEqualTo(503);
        assertThat(r.bodyText()).as(call).isEqualTo(ERROR);
      }
      assertThat(FIX.totalHits()).as("aucun amont appelé").isZero();

      Files.writeString(file, FIX.upstreamsContent(Map.of()));

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200));
      assertThat(RawHttp.send(port, "GET", "/api/boards", bearer).bodyText())
          .isEqualTo("BOARD_T1_UPSTREAM");
    }
  }
}
