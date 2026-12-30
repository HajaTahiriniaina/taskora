package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import com.taskora.gateway.support.UpstreamsFiles;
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

/** SC-GW-019 — après une première lecture réussie, et fichier réduit à une ligne reconnue. */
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
    FIX.writeUpstreams();
    awaitMe("IDENTITY");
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
  @ValueSource(strings = {"supprimé", "vidé", "sans ligne reconnue", "gel seul"})
  @DisplayName(
      "SC-GW-019 — fichier devenu illisible après une lecture : valeurs gardées, santé UP, WARN")
  void valuesAreKeptAfterAFirstRead(String state) {
    try (LogCapture logs = new LogCapture()) {
      switch (state) {
        case "supprimé" -> FIX.deleteUpstreamsFile();
        case "vidé" -> FIX.writeRaw("");
        case "gel seul" -> FIX.writeRaw(UpstreamsFiles.line("identity_write_freeze", "off") + "\n");
        default -> FIX.writeRaw("bruit\n");
      }

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() -> assertThat(logs.events()).anyMatch(e -> e.getLevel() == Level.WARN));
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(servedBy("/api/me")).isEqualTo("IDENTITY");
            assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
          });
    }
  }

  @Test
  @DisplayName(
      "SC-GW-019, SC-RETRAIT-011 — lignes retirées d'un fichier lisible : routage inchangé, aucun WARN")
  void removedLinesChangeNothing() {
    try (LogCapture logs = new LogCapture()) {
      FIX.writeRaw(UpstreamsFiles.line("upstream_api_gateway", "gateway:8080") + "\n");

      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(servedBy("/api/me")).isEqualTo("IDENTITY");
            assertThat(servedBy("/api/boards")).isEqualTo("BOARD");
          });
      assertThat(logs.events())
          .noneMatch(e ->
              e.getLevel() == Level.WARN && e.getLoggerName().startsWith("com.taskora.gateway"));
    }
  }
}
