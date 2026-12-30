package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.GatewayApplication;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-GW-019 — décision de Paul du 23/12 : une ligne qui cite une clé connue sans être lisible rend
 * tout le fichier invalide (503 à la première lecture, dernières valeurs gardées ensuite). Seule
 * une clé réellement absente prend sa valeur par défaut ; commentaires et lignes vides restent
 * admis.
 */
class UpstreamsFileBrokenLineTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final String ERROR = "{\"error\":\"Erreur interne du serveur.\"}";
  private static final Duration POLL = Duration.ofMillis(50);
  private static final String MARKER = "marker-4242";

  @TempDir Path dir;

  /** Variantes cassées d'une ligne de {@code taskora-upstream}, pour une variable et une valeur. */
  static Stream<Arguments> brokenLines() {
    Map<String, String> syntax =
        Map.ofEntries(
            Map.entry("guillemets absents", "map \"\" $%s { default %s; }"),
            Map.entry("guillemet ouvrant absent", "map \"\" $%s { default %s\"; }"),
            Map.entry("guillemet fermant absent", "map \"\" $%s { default \"%s; }"),
            Map.entry("guillemets simples", "map \"\" $%s { default '%s'; }"),
            Map.entry("point-virgule absent", "map \"\" $%s { default \"%s\" }"),
            Map.entry("accolade fermante absente", "map \"\" $%s { default \"%s\";"),
            Map.entry("accolade ouvrante absente", "map \"\" $%s default \"%s\"; }"),
            Map.entry("default absent", "map \"\" $%s { \"%s\"; }"),
            Map.entry("source \"\" mal fermée", "map \" $%s { default \"%s\"; }"),
            Map.entry("dollar absent", "map \"\" %s { default \"%s\"; }"),
            Map.entry("ligne tronquée", "map \"\" $%s { def"));
    return syntax.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(e -> Arguments.of(e.getKey(), e.getValue()));
  }

  /** Remplace la ligne d'une variable par une autre. */
  private static String withLine(String content, String variable, String line) {
    String replaced =
        content
            .lines()
            .map(l -> l.contains("$" + variable + " ") ? line : l)
            .reduce("", (a, b) -> a + b + "\n");
    assertThat(replaced).as("ligne de %s remplacée", variable).contains(line);
    return replaced;
  }

  private Path write(String content) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, content);
    return file;
  }

  private static void assertRefused(Path file) {
    try (UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
      assertThat(source.loaded()).as("fichier invalide : aucune valeur chargée").isFalse();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("brokenLines")
  @DisplayName(
      "SC-GW-019 — ligne d'une clé connue illisible à la première lecture : rien de chargé")
  void brokenSyntaxOnFirstReadLoadsNothing(String label, String template) throws IOException {
    String line = template.formatted("upstream_identity", "identity:8080");

    assertRefused(write(withLine(FIX.upstreamsContent(Map.of()), "upstream_identity", line)));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "upstream_identity",
        "upstream_board_t1",
        "upstream_board_t2",
        "upstream_board_t3",
        "upstream_board_t4",
        "upstream_board_t5",
        "upstream_attachment_t1",
        "upstream_attachment_t2",
        "upstream_attachment_t3",
        "upstream_attachment_t4",
        "upstream_notification_t1",
        "upstream_notification_t2",
        "upstream_notification_t3",
        "upstream_import_t1",
        "upstream_import_t2"
      })
  @DisplayName("SC-GW-019 — chaque clé d'amont connue : ligne illisible, rien de chargé")
  void everyKnownUpstreamKeyIsProtected(String variable) throws IOException {
    String line = "map \"\" $%s { default \"api:80\" }".formatted(variable);

    assertRefused(write(withLine(FIX.upstreamsContent(Map.of()), variable, line)));
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        "map \"\" $gateway_login_limit { default on; }",
        "map \"\" $gateway_login_limit { default \"on\" }",
        "map \"\" $gateway_login_limit { default \"on\";"
      })
  @DisplayName(
      "SC-GW-019 — ligne GATEWAY_LOGIN_LIMIT illisible à la première lecture : rien chargé")
  void brokenLoginLimitLineOnFirstReadLoadsNothing(String line) throws IOException {
    assertRefused(write(FIX.upstreamsContent(Map.of()) + line + "\n"));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"upstream_identity", "upstream_import_t2"})
  @DisplayName(
      "SC-GW-019 — ligne illisible : santé et /api/** en 503 au démarrage, UP une fois corrigée, puis valeurs gardées")
  void brokenLineGives503ThenKeepsLastValues(String variable) throws IOException {
    String valid = FIX.upstreamsContent(Map.of());
    String broken =
        withLine(valid, variable, "map \"\" $%s { default api:80; }".formatted(variable));
    Path file = write(broken);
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

      Files.writeString(file, valid);
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200));

      try (LogCapture logs = new LogCapture()) {
        Files.writeString(file, broken);
        await()
            .atMost(Duration.ofSeconds(10))
            .untilAsserted(
                () -> assertThat(logs.events()).anyMatch(e -> e.getLevel() == Level.WARN));
      }
      assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
      assertThat(RawHttp.send(port, "GET", "/api/me", bearer).bodyText())
          .isEqualTo("IDENTITY_UPSTREAM");
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("brokenLines")
  @DisplayName(
      "SC-GW-019 — relecture avec une ligne illisible : tout le fichier est écarté, dernières valeurs gardées")
  void brokenSyntaxOnReloadKeepsEveryLastValue(String label, String template) {
    FIX.writeRaw(
        FIX.upstreamsContent(
                Map.of("IDENTITY_UPSTREAM", "identity:8080", "BOARD_T2_UPSTREAM", "board:8080"))
            + "map \"\" $gateway_login_limit { default \"on\"; }\n");

    try (UpstreamsFileSource source = UpstreamsFileSource.watch(FIX.upstreamsFile, POLL);
        LogCapture logs = new LogCapture()) {
      assertThat(source.isOn()).isTrue();
      // Les autres lignes changent aussi : rien de ce fichier ne doit être pris.
      String changed =
          FIX.upstreamsContent(
                  Map.of(
                      "IDENTITY_UPSTREAM", "identity:8080", "BOARD_T2_UPSTREAM", "board-bis:8080"))
              + "map \"\" $gateway_login_limit { default \"off\"; }\n";
      String line = template.formatted("upstream_identity", MARKER + ":8080");

      FIX.writeRaw(withLine(changed, "upstream_identity", line));

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(logs.events()).anyMatch(e -> e.getLevel() == Level.WARN));
      await()
          .during(Duration.ofMillis(300))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(source.loaded()).isTrue();
            assertThat(source.current().hostPort(Family.IDENTITY)).isEqualTo("identity:8080");
            assertThat(source.current().hostPort(Family.BOARD_T2)).isEqualTo("board:8080");
            assertThat(source.isOn()).isTrue();
          });
      assertThat(logs.all()).doesNotContain(MARKER);

      // Fichier corrigé : relu sans redémarrage.
      FIX.writeRaw(changed);
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> {
            assertThat(source.current().hostPort(Family.BOARD_T2)).isEqualTo("board-bis:8080");
            assertThat(source.isOn()).isFalse();
          });
    }
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        "",
        "   ",
        "# commentaire libre",
        "# map \"\" $upstream_identity { default api:80 }",
        "   # $gateway_login_limit à activer plus tard",
        "map \"\" $cle_future { default \"valeur libre\"; }",
        "map \"\" $upstream_board_t6 { default \"board:8080\"; }",
        "map \"\" $identity_write_freeze { default \"on\"; }",
        "map \"\" $upstream_identity_ancien { default api:80 }"
      })
  @DisplayName(
      "SC-GW-019 — commentaire, ligne vide ou clé inconnue ajoutés : le fichier reste valide")
  void commentsBlankLinesAndUnknownKeysStayAdmitted(String extra) throws IOException {
    Path file =
        write(FIX.upstreamsContent(Map.of("IDENTITY_UPSTREAM", "identity:8080")) + extra + "\n");

    try (UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.current().hostPort(Family.IDENTITY)).isEqualTo("identity:8080");
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"ligne retirée", "ligne commentée"})
  @DisplayName(
      "SC-GW-019, SC-RETRAIT-011 — clé réellement absente à la première lecture : service Java, fichier valide")
  void trulyAbsentKeyTakesTheDefault(String state) throws IOException {
    String content = FIX.upstreamsContent(Map.of("BOARD_T1_UPSTREAM", "board-bis:8080"));
    String line =
        "ligne commentée".equals(state)
            ? "# map \"\" $upstream_identity { default \"identity:8080\"; }"
            : "";

    try (UpstreamsFileSource source =
        UpstreamsFileSource.watch(write(withLine(content, "upstream_identity", line)), POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.current().hostPort(Family.IDENTITY)).isEqualTo("identity:8080");
      assertThat(source.current().hostPort(Family.BOARD_T1)).isEqualTo("board-bis:8080");
    }
  }
}
