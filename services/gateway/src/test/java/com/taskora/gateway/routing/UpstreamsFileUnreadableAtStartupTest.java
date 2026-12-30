package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-GW-019 (G-ADR-12) — fichier d'amonts illisible AU DÉMARRAGE : santé 503, 503 sur /api/**,
 * aucun amont appelé ; la gateway en sort seule dès que le fichier est lisible.
 */
class UpstreamsFileUnreadableAtStartupTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final String ERROR = "{\"error\":\"Erreur interne du serveur.\"}";

  @TempDir Path dir;

  private void prepare(Path file, String state) throws IOException {
    switch (state) {
      case "absent" -> {
        // rien à créer
      }
      case "sans droit de lecture" -> {
        Files.writeString(file, FIX.upstreamsContent());
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        if (Files.isReadable(file)) {
          // exécution en root : un répertoire reste illisible comme fichier
          Files.delete(file);
          Files.createDirectory(file);
        }
      }
      case "vide" -> Files.writeString(file, "");
      case "gel seul" ->
          Files.writeString(file, "map \"\" $identity_write_freeze { default \"off\"; }\n");
      case "tranche illisible seule" ->
          Files.writeString(file, "map \"\" $upstream_identity { default api:80 }\n");
      case "commentaires seuls" ->
          Files.writeString(file, "# map \"\" $upstream_api_gateway { default \"legacy\"; }\n");
      default ->
          Files.writeString(
              file,
              "# aucune ligne reconnue\nmap \"\" $identity_write_freeze { default \"off\"; }\nbruit\n");
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "absent",
        "sans droit de lecture",
        "vide",
        "sans ligne reconnue",
        "gel seul",
        "tranche illisible seule",
        "commentaires seuls"
      })
  @DisplayName(
      "SC-GW-019 — démarrage sans fichier d'amonts lisible : santé 503, /api/** en 503, puis UP sans redémarrage")
  void startupWithoutReadableFileServesNothing(String state) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    prepare(file, state);
    FIX.resetAll();

    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(com.taskora.gateway.GatewayApplication.class)
            .web(WebApplicationType.REACTIVE)
            .run(FIX.arguments(file))) {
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

      if (Files.exists(file)) {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwx------"));
        Files.delete(file);
      }
      Files.writeString(file, FIX.upstreamsContent());

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200));
      assertThat(RawHttp.send(port, "GET", "/api/boards", bearer).bodyText()).isEqualTo("BOARD");
    }
  }
}
