package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-019 — après une première lecture réussie, et clé connue absente d'un fichier lisible. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class UpstreamsFileAfterFirstReadTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    FIX.writeUpstreams(Map.of());
    awaitMe("IDENTITY_UPSTREAM");
  }

  private String servedBy(String path) {
    RawHttp.Response r = RawHttp.send(port, "GET", path, FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  private void awaitMe(String expected) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(servedBy("/api/me")).isEqualTo(expected));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"supprimé", "vidé", "sans ligne reconnue"})
  @DisplayName(
      "SC-GW-019 — fichier devenu illisible après une lecture : valeurs gardées, santé UP, WARN")
  void valuesAreKeptAfterAFirstRead(String state) {
    try (LogCapture logs = new LogCapture()) {
      switch (state) {
        case "supprimé" -> FIX.deleteUpstreamsFile();
        case "vidé" -> FIX.writeRaw("");
        default -> FIX.writeRaw("bruit\n");
      }

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(logs.events()).anyMatch(e -> e.getLevel() == Level.WARN));
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(servedBy("/api/me")).isEqualTo("IDENTITY_UPSTREAM");
            assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
          });
    }
  }

  @Test
  @DisplayName(
      "SC-GW-019, SC-RETRAIT-011 — clé connue absente d'un fichier lisible : service Java et WARN qui nomme la clé")
  void missingKeyFallsBackToDefaultAndIsNamed() {
    String without =
        FIX.upstreamsContent(Map.of())
            .lines()
            .filter(line -> !line.contains("$upstream_identity "))
            .reduce("", (a, b) -> a + b + "\n");

    try (LogCapture logs = new LogCapture()) {
      FIX.writeRaw(without);

      // TargetRecorder répond la cible à la place du service, sans l'appeler.
      awaitMe("identity:8080");
      assertThat(logs.events())
          .anyMatch(e ->
              e.getLevel() == Level.WARN && e.getFormattedMessage().contains("IDENTITY_UPSTREAM"));
      assertThat(servedBy("/api/boards")).isEqualTo("BOARD_T1_UPSTREAM");
    }
  }
}
