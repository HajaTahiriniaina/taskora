package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.domain.routing.UpstreamSettings;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.JavaServices;
import com.taskora.gateway.support.LogCapture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-RETRAIT-011 — clé absente, ou qui porte {@code api:80} (refusé) : service Java de sa famille
 * et WARN, dès la première lecture du fichier.
 */
class JavaServiceDefaultsTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final Duration POLL = Duration.ofMillis(50);

  @TempDir Path dir;

  static Stream<String> keys() {
    return GatewayFixture.KEYS.stream();
  }

  private Path write(String content) throws IOException {
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, content);
    return file;
  }

  private static List<String> warnings(LogCapture logs) {
    return logs.events().stream()
        .filter(e -> e.getLevel() == Level.WARN)
        // Seuls les journaux de la gateway : ceux des bibliothèques ne disent rien des clés.
        .filter(e -> e.getLoggerName().startsWith("com.taskora.gateway"))
        .map(ILoggingEvent::getFormattedMessage)
        .toList();
  }

  private static void assertOthersTakenFromTheFile(UpstreamsFileSource source, String except) {
    for (String other : GatewayFixture.KEYS) {
      if (!other.equals(except)) {
        assertThat(source.current().hostPort(JavaServices.family(other)))
            .as(other)
            .isEqualTo(FIX.hostPort(other));
      }
    }
  }

  @Test
  @DisplayName("SC-RETRAIT-011 — sans réglage, chaque famille vaut son service Java")
  void defaultsAreTheJavaServices() {
    for (String key : GatewayFixture.KEYS) {
      assertThat(UpstreamSettings.defaults().hostPort(JavaServices.family(key)))
          .as(key)
          .isEqualTo(JavaServices.forKey(key));
    }
    assertThat(Family.values()).hasSize(GatewayFixture.KEYS.size() + 1);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("keys")
  @DisplayName("SC-RETRAIT-011 — clé absente : service Java de la famille et WARN qui la nomme")
  void absentKeyTakesTheJavaService(String key) throws IOException {
    String variable =
        "$upstream_" + key.replace("_UPSTREAM", "").toLowerCase(java.util.Locale.ROOT);
    String content =
        FIX.upstreamsContent(Map.of())
            .lines()
            .filter(line -> !line.contains(variable + " "))
            .reduce("", (a, b) -> a + b + "\n");

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source = UpstreamsFileSource.watch(write(content), POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.current().hostPort(JavaServices.family(key)))
          .isEqualTo(JavaServices.forKey(key));
      assertThat(warnings(logs)).singleElement().asString().contains(key);
      assertOthersTakenFromTheFile(source, key);
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("keys")
  @DisplayName(
      "SC-RETRAIT-011 — api:80 à la première lecture : refusé pour cette clé seule, WARN clé, api:80, adresse")
  void apiUpstreamIsRefusedAtFirstRead(String key) throws IOException {
    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source =
            UpstreamsFileSource.watch(write(FIX.upstreamsContent(Map.of(key, "api:80"))), POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.current().hostPort(JavaServices.family(key)))
          .isEqualTo(JavaServices.forKey(key));
      assertThat(warnings(logs))
          .singleElement()
          .asString()
          .contains(key)
          .contains("api:80")
          .contains(JavaServices.forKey(key));
      assertOthersTakenFromTheFile(source, key);
      assertThat(logs.all()).contains(key + "=" + JavaServices.forKey(key));
    }
  }

  @Test
  @DisplayName(
      "SC-RETRAIT-011 — toutes les clés à api:80 : fichier reconnu, gateway prête, services Java")
  void fileWithOnlyApiValuesIsStillRead() throws IOException {
    StringBuilder content = new StringBuilder();
    FIX.upstreamsContent(Map.of())
        .lines()
        .forEach(line ->
            content
                .append(line.replaceAll("\"127\\.0\\.0\\.1:[0-9]+\"", "\"api:80\""))
                .append('\n'));

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source = UpstreamsFileSource.watch(write(content.toString()), POLL)) {
      assertThat(source.loaded()).isTrue();
      for (String key : GatewayFixture.KEYS) {
        assertThat(source.current().hostPort(JavaServices.family(key)))
            .as(key)
            .isEqualTo(JavaServices.forKey(key));
      }
      assertThat(warnings(logs)).hasSize(GatewayFixture.KEYS.size());
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"api:8080", "api:800", "my-api:80", "api-bis:80", "board-bis:8080"})
  @DisplayName("SC-RETRAIT-011 — seule la valeur exacte api:80 est refusée")
  void onlyTheExactValueIsRefused(String value) throws IOException {
    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source =
            UpstreamsFileSource.watch(
                write(FIX.upstreamsContent(Map.of("BOARD_T1_UPSTREAM", value))), POLL)) {
      assertThat(source.current().hostPort(Family.BOARD_T1)).isEqualTo(value);
      assertThat(warnings(logs)).isEmpty();
    }
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("keys")
  @DisplayName("SC-RETRAIT-011 — le WARN d'une clé refusée donne une réparation qui marche")
  void refusedKeyWarningGivesAWorkingRepair(String key) throws IOException {
    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source =
            UpstreamsFileSource.watch(write(FIX.upstreamsContent(Map.of(key, "api:80"))), POLL)) {
      assertThat(source.loaded()).isTrue();
      // Texte seulement : « set » échoue tant que le fichier contient api:80.
      assertThat(warnings(logs))
          .singleElement()
          .asString()
          .contains("taskora-upstream web init --replace-api")
          .contains(key)
          .contains("api:80")
          .contains(JavaServices.forKey(key))
          .doesNotContain("taskora-upstream set");
    }
  }

  static Stream<Arguments> equivalentSpellings() {
    return keys().flatMap(key -> Stream.of("api:080", "api:0080").map(v -> Arguments.of(key, v)));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("equivalentSpellings")
  @DisplayName("SC-RETRAIT-011 — api:080 et api:0080 à la première lecture : refusés comme api:80")
  void equivalentSpellingsAreRefusedAtFirstRead(String key, String value) throws IOException {
    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source =
            UpstreamsFileSource.watch(write(FIX.upstreamsContent(Map.of(key, value))), POLL)) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.current().hostPort(JavaServices.family(key)))
          .isEqualTo(JavaServices.forKey(key));
      assertThat(warnings(logs))
          .singleElement()
          .asString()
          .contains(key)
          .contains(value)
          .contains(JavaServices.forKey(key));
      assertOthersTakenFromTheFile(source, key);
      assertThat(logs.all()).contains(key + "=" + JavaServices.forKey(key));
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"api:8080", "api-bis:80", "board-api:80"})
  @DisplayName("SC-RETRAIT-011 — contre-exemples : pris normalement à la première lecture")
  void neighbouringValuesAreTakenAtFirstRead(String value) throws IOException {
    for (String key : GatewayFixture.KEYS) {
      try (LogCapture logs = new LogCapture();
          UpstreamsFileSource source =
              UpstreamsFileSource.watch(write(FIX.upstreamsContent(Map.of(key, value))), POLL)) {
        assertThat(source.current().hostPort(JavaServices.family(key))).as(key).isEqualTo(value);
        assertThat(warnings(logs)).as(key).isEmpty();
      }
    }
  }
}
