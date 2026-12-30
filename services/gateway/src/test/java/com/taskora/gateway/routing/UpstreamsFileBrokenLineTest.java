package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.GatewayApplication;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.UpstreamsFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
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
 * SC-GW-019 — décision de Paul du 23/12 : une ligne qui cite {@code $gateway_login_limit} sans être
 * lisible rend tout le fichier invalide (503 à la première lecture, dernières valeurs gardées
 * ensuite), dans l'ancien comme dans le nouveau format. Les autres lignes ne sont pas interprétées.
 */
class UpstreamsFileBrokenLineTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final String ERROR = "{\"error\":\"Erreur interne du serveur.\"}";
  private static final Duration POLL = Duration.ofMillis(50);
  private static final String MARKER = "marker-4242";
  private static final String LIMIT = "gateway_login_limit";

  @TempDir Path dir;

  /** Les deux formats, à partir de la valeur de la limite de connexion. */
  private static final Map<String, Function<String, String>> FORMATS =
      Map.of("ancien", UpstreamsFiles::oldFormat, "nouveau", UpstreamsFiles::newFormat);

  /** Variantes cassées d'une ligne de {@code taskora-upstream}, pour une variable et une valeur. */
  private static Map<String, String> syntax() {
    return Map.ofEntries(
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
  }

  static Stream<Arguments> brokenLines() {
    return Stream.of("ancien", "nouveau")
        .flatMap(format ->
            syntax().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> Arguments.of(format, e.getKey(), e.getValue())));
  }

  private Path write(String content) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, content);
    return file;
  }

  private static List<String> warnings(LogCapture logs) {
    return logs.events().stream()
        .filter(e -> e.getLevel() == Level.WARN)
        .filter(e -> e.getLoggerName().startsWith("com.taskora.gateway"))
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  @ParameterizedTest(name = "{0}, {1}")
  @MethodSource("brokenLines")
  @DisplayName("SC-GW-019 — ligne de la limite illisible à la première lecture : rien de chargé")
  void brokenSyntaxOnFirstReadLoadsNothing(String format, String label, String template)
      throws IOException {
    String line = template.formatted(LIMIT, "on");
    Path file = write(UpstreamsFiles.withLine(FORMATS.get(format).apply("on"), LIMIT, line));

    try (UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
      assertThat(source.loaded()).as("fichier invalide : aucune valeur chargée").isFalse();
      assertThat(source.isOn()).isFalse();
    }
  }

  static Stream<Arguments> ignoredVariables() {
    return Stream.concat(
            UpstreamsFiles.SLICE_VARIABLES.stream(),
            Stream.of("upstream_api_gateway", "identity_write_freeze", "trash_purge_owner"))
        .map(Arguments::of);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("ignoredVariables")
  @DisplayName("SC-GW-019 — ligne illisible d'une autre variable : ignorée, sans WARN")
  void brokenLineOfAnotherVariableIsIgnored(String variable) throws IOException {
    String line = "map \"\" $%s { default \"api:80\" }".formatted(variable);
    Path file = write(UpstreamsFiles.withLine(UpstreamsFiles.oldFormat("on"), variable, line));

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.isOn()).isTrue();
      assertThat(warnings(logs)).isEmpty();
    }
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        "map \"\" $gateway_login_limit { default on; }",
        "map \"\" $gateway_login_limit { default \"on\" }",
        "map \"\" $gateway_login_limit { default \"on\";"
      })
  @DisplayName(
      "SC-GW-019 — ligne GATEWAY_LOGIN_LIMIT illisible ajoutée à une ligne valide : rien chargé")
  void brokenLoginLimitLineOnFirstReadLoadsNothing(String line) throws IOException {
    for (String format : List.of("ancien", "nouveau")) {
      Path file = write(FORMATS.get(format).apply("off") + line + "\n");

      try (UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
        assertThat(source.loaded()).as(format).isFalse();
      }
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"ancien", "nouveau"})
  @DisplayName(
      "SC-GW-019 — ligne illisible : santé et /api/** en 503 au démarrage, UP une fois corrigée, puis valeurs gardées")
  void brokenLineGives503ThenKeepsLastValues(String format) throws IOException {
    String valid = FORMATS.get(format).apply("off");
    String broken =
        UpstreamsFiles.withLine(valid, LIMIT, "map \"\" $gateway_login_limit { default on; }");
    Path file = write(broken);
    FIX.resetAll();

    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(GatewayApplication.class)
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

      Files.writeString(file, valid);
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200));

      try (LogCapture logs = new LogCapture()) {
        Files.writeString(file, broken);
        await()
            .atMost(Duration.ofSeconds(10))
            .untilAsserted(() -> assertThat(warnings(logs)).isNotEmpty());
      }
      assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
      assertThat(RawHttp.send(port, "GET", "/api/me", bearer).bodyText()).isEqualTo("IDENTITY");
    }
  }

  @ParameterizedTest(name = "{0}, {1}")
  @MethodSource("brokenLines")
  @DisplayName(
      "SC-GW-019 — relecture avec une ligne illisible : tout le fichier est écarté, dernières valeurs gardées")
  void brokenSyntaxOnReloadKeepsEveryLastValue(String format, String label, String template) {
    FIX.writeRaw(FORMATS.get(format).apply("on"));

    try (UpstreamsFileSource source = UpstreamsFileSource.watch(FIX.upstreamsFile, POLL);
        LogCapture logs = new LogCapture()) {
      assertThat(source.isOn()).isTrue();
      // La ligne valide passe à « off » : rien de ce fichier ne doit être pris.
      String changed = FORMATS.get(format).apply("off");

      FIX.writeRaw(changed + template.formatted(LIMIT, MARKER) + "\n");

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(warnings(logs)).isNotEmpty());
      await()
          .during(Duration.ofMillis(300))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(source.loaded()).isTrue();
            assertThat(source.isOn()).isTrue();
          });
      assertThat(logs.all()).doesNotContain(MARKER);

      // Fichier corrigé : relu sans redémarrage.
      FIX.writeRaw(changed);
      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(source.isOn()).isFalse());
    }
  }

  static Stream<Arguments> badLimitValues() {
    return Stream.of("ancien", "nouveau")
        .flatMap(
            format -> Stream.of("", "ON", "1", MARKER).map(value -> Arguments.of(format, value)));
  }

  @ParameterizedTest(name = "{0} [{1}]")
  @MethodSource("badLimitValues")
  @DisplayName(
      "SC-GW-019, SC-GW-025 — limite hors format : WARN sans la valeur, off à la première lecture, état gardé ensuite")
  void invalidLoginLimitValueKeepsThePreviousState(String format, String value) throws IOException {
    Path first = write(FORMATS.get(format).apply(value));
    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source = UpstreamsFileSource.watch(first, POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.isOn()).isFalse();
      assertThat(warnings(logs)).singleElement().asString().contains("GATEWAY_LOGIN_LIMIT");
      assertThat(logs.all()).doesNotContain(MARKER);
    }

    FIX.writeRaw(FORMATS.get(format).apply("on"));
    try (UpstreamsFileSource source = UpstreamsFileSource.watch(FIX.upstreamsFile, POLL);
        LogCapture logs = new LogCapture()) {
      FIX.writeRaw(FORMATS.get(format).apply(value));

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(warnings(logs)).isNotEmpty());
      assertThat(source.loaded()).isTrue();
      assertThat(source.isOn()).isTrue();
      assertThat(logs.all()).doesNotContain(MARKER);
    }
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        "",
        "   ",
        "# commentaire libre",
        "# map \"\" $gateway_login_limit { default on }",
        "   # $gateway_login_limit à activer plus tard",
        "map \"\" $cle_future { default \"valeur libre\"; }",
        "map \"\" $gateway_login_limit_ancien { default on }"
      })
  @DisplayName(
      "SC-GW-019 — commentaire, ligne vide ou clé inconnue ajoutés : le fichier reste valide")
  void commentsBlankLinesAndUnknownKeysStayAdmitted(String extra) throws IOException {
    for (String format : List.of("ancien", "nouveau")) {
      Path file = write(FORMATS.get(format).apply("on") + extra + "\n");

      try (UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
        assertThat(source.loaded()).as(format).isTrue();
        assertThat(source.isOn()).as(format).isTrue();
      }
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"", "# map \"\" $gateway_login_limit { default \"on\"; }"})
  @DisplayName(
      "SC-GW-019, SC-GW-025 — ligne de la limite retirée ou commentée : off, fichier valide")
  void absentLoginLimitIsOff(String line) throws IOException {
    for (String format : List.of("ancien", "nouveau")) {
      Path file = write(UpstreamsFiles.withLine(FORMATS.get(format).apply("on"), LIMIT, line));

      try (UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
        assertThat(source.loaded()).as(format).isTrue();
        assertThat(source.isOn()).as(format).isFalse();
      }
    }
  }
}
