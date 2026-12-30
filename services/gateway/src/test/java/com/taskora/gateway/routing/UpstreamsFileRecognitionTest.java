package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.UpstreamsFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-GW-019 — un fichier est reconnu dès qu'il a une ligne {@code map} lisible de variable {@code
 * $upstream_*} ou {@code $gateway_login_limit} ; sinon il vaut un fichier illisible.
 */
class UpstreamsFileRecognitionTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final Duration POLL = Duration.ofMillis(50);

  @TempDir Path dir;

  static Stream<Arguments> recognized() {
    return Stream.of(
        Arguments.of(
            "api_gateway seule", UpstreamsFiles.line("upstream_api_gateway", "gateway:8080")),
        Arguments.of("legacy seul", UpstreamsFiles.line("upstream_api_gateway", "legacy")),
        Arguments.of("limite seule", UpstreamsFiles.line("gateway_login_limit", "off")),
        Arguments.of("une tranche seule", UpstreamsFiles.line("upstream_board_t1", "board:8080")),
        Arguments.of("tranche à api:80 seule", UpstreamsFiles.line("upstream_identity", "api:80")),
        Arguments.of("tranche hors format seule", UpstreamsFiles.line("upstream_import_t2", "x y")),
        Arguments.of("variable upstream inconnue", UpstreamsFiles.line("upstream_futur", "a:1")));
  }

  static Stream<Arguments> unrecognized() {
    return Stream.of(
        Arguments.of("vide", ""),
        Arguments.of("bruit", "bruit\n"),
        Arguments.of("commentaire", "# " + UpstreamsFiles.line("upstream_api_gateway", "legacy")),
        Arguments.of("gel seul", UpstreamsFiles.line("identity_write_freeze", "off")),
        Arguments.of("purge seule", UpstreamsFiles.line("trash_purge_owner", "board")),
        Arguments.of("tranche illisible seule", "map \"\" $upstream_identity { default api:80 }"),
        Arguments.of(
            "api_gateway illisible seule", "map \"\" $upstream_api_gateway { default legacy }"));
  }

  private static List<String> warnings(LogCapture logs) {
    return logs.events().stream()
        .filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
        .filter(e -> e.getLoggerName().startsWith("com.taskora.gateway"))
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  private Path write(String content) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, content);
    return file;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("recognized")
  @DisplayName("SC-GW-019 — une seule ligne reconnue : fichier chargé, aucun WARN")
  void oneRecognizedLineIsEnough(String label, String content) throws IOException {
    Path file = write(content + "\n");

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.isOn()).isFalse();
      assertThat(warnings(logs)).isEmpty();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unrecognized")
  @DisplayName("SC-GW-019 — aucune ligne reconnue à la première lecture : non prête, WARN")
  void nothingRecognizedIsNotLoaded(String label, String content) throws IOException {
    Path file = write(content);

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source = UpstreamsFileSource.watch(file, POLL)) {
      assertThat(source.loaded()).isFalse();
      assertThat(warnings(logs)).isNotEmpty();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unrecognized")
  @DisplayName("SC-GW-019 — aucune ligne reconnue après une lecture : état gardé, WARN")
  void nothingRecognizedKeepsTheState(String label, String content) {
    FIX.writeRaw(UpstreamsFiles.newFormat("on"));

    try (UpstreamsFileSource source = UpstreamsFileSource.watch(FIX.upstreamsFile, POLL);
        LogCapture logs = new LogCapture()) {
      assertThat(source.isOn()).isTrue();

      FIX.writeRaw(content);

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(warnings(logs)).isNotEmpty());
      assertThat(source.loaded()).isTrue();
      assertThat(source.isOn()).isTrue();
    }
  }
}
