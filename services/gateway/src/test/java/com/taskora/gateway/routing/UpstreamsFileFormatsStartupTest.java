package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.GatewayApplication;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.JavaServices;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RouteSamples;
import com.taskora.gateway.support.TargetRecorder;
import com.taskora.gateway.support.UpstreamsFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-GW-001, SC-GW-019, SC-RETRAIT-011 — l'application complète, avec les adresses
 * d'application.yml, démarre sur l'ancien comme sur le nouveau fichier d'amonts : toute clé par
 * tranche est ignorée, quelle que soit sa valeur. {@link TargetRecorder} note la cible sans
 * l'appeler.
 */
class UpstreamsFileFormatsStartupTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @TempDir Path dir;

  private static final List<String> BAD_VALUES =
      List.of(
          "Board:8080",
          "board",
          "http://identity:8080",
          "import_service:8080",
          "",
          "MARQUEUR 4242;rm");

  /** Ancien format dont chaque clé de tranche porte la même valeur. */
  private static String every(String value) {
    return UpstreamsFiles.oldFormat("off", v -> UpstreamsFiles.line(v, value));
  }

  static Stream<Arguments> files() {
    AtomicInteger bad = new AtomicInteger();
    AtomicInteger one = new AtomicInteger();
    return Stream.of(
        Arguments.of("ancien, clés valides", UpstreamsFiles.oldFormat("off"), false),
        Arguments.of("ancien, clés valides, limite on", UpstreamsFiles.oldFormat("on"), true),
        Arguments.of("ancien, autre adresse valide", every("board-bis:8080"), false),
        Arguments.of("ancien, tout à api:80", every("api:80"), false),
        Arguments.of("ancien, tout à api:080", every("api:080"), false),
        Arguments.of(
            "ancien, valeurs hors format",
            UpstreamsFiles.oldFormat(
                "off",
                v ->
                    UpstreamsFiles.line(
                        v, BAD_VALUES.get(bad.getAndIncrement() % BAD_VALUES.size()))),
            false),
        Arguments.of(
            "ancien, lignes illisibles",
            UpstreamsFiles.oldFormat("on", "map \"\" $%s { default api:80 }"::formatted),
            true),
        Arguments.of(
            "ancien, une clé sur deux absente",
            UpstreamsFiles.oldFormat(
                "off", v -> one.getAndIncrement() % 2 == 0 ? "" : UpstreamsFiles.line(v, "api:80")),
            false),
        Arguments.of("nouveau", UpstreamsFiles.newFormat("off"), false),
        Arguments.of("nouveau, limite on", UpstreamsFiles.newFormat("on"), true),
        Arguments.of(
            "nouveau, legacy",
            UpstreamsFiles.withLine(
                UpstreamsFiles.newFormat("off"),
                "upstream_api_gateway",
                UpstreamsFiles.line("upstream_api_gateway", "legacy")),
            false));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("files")
  @DisplayName(
      "SC-GW-001, SC-GW-019, SC-RETRAIT-011 — démarrage : santé 200, chaque groupe de routes vers son"
          + " service, aucun WARN, GATEWAY_LOGIN_LIMIT suivie")
  void startsOnBothFormats(String label, String content, boolean limit) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, content);
    FIX.resetAll();
    AtomicReference<LogCapture> capture = new AtomicReference<>();

    // La capture est posée après l'initialisation de Logback, qui retirerait un appender antérieur.
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(GatewayApplication.class, TargetRecorder.class)
            .web(WebApplicationType.REACTIVE)
            .initializers(c -> capture.set(new LogCapture()))
            .run(FIX.argumentsWithDefaultAddresses(file))) {
      int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
      TargetRecorder recorder = context.getBean(TargetRecorder.class);
      String bearer = FIX.bearer("camille@exemple.fr");

      assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
      for (RouteSamples.Sample sample : RouteSamples.ALL) {
        String expected = JavaServices.address(sample.service());
        recorder.clear();

        RawHttp.Response r = RawHttp.send(port, sample.method(), sample.path(), bearer);

        assertThat(r.status()).as(sample.request()).isEqualTo(200);
        assertThat(recorder.targets()).as(sample.request()).containsExactly(expected);
      }
      assertThat(context.getBean(UpstreamsFileSource.class).isOn()).isEqualTo(limit);
      assertThat(FIX.totalHits()).isZero();

      LogCapture logs = capture.get();
      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(logs.all()).contains("GET /api/me 200 IDENTITY"));
      assertThat(
              logs.events().stream()
                  .filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                  .filter(e -> e.getLoggerName().startsWith("com.taskora.gateway"))
                  .map(ILoggingEvent::getFormattedMessage))
          .isEmpty();
    } finally {
      if (capture.get() != null) {
        capture.get().close();
      }
    }
  }
}
