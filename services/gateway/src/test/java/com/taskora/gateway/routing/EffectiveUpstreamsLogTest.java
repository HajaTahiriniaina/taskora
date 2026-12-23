package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-GW-028 — chaque changement d'amont écrit une ligne INFO « clé ancienne → nouvelle ». */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EffectiveUpstreamsLogTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;

  @BeforeEach
  void initialFileIsRead() {
    FIX.writeUpstreams(Map.of());
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          assertThat(servedBy("/api/me")).isEqualTo("IDENTITY_UPSTREAM");
          assertThat(servedBy("/api/cards/1")).isEqualTo("BOARD_T2_UPSTREAM");
        });
  }

  private String servedBy(String path) {
    return RawHttp.send(port, "GET", path, FIX.bearer("camille@exemple.fr")).bodyText();
  }

  private static List<String> infoLines(LogCapture logs, String key) {
    return logs.events().stream()
        .filter(e -> e.getLevel() == Level.INFO)
        .map(ILoggingEvent::getFormattedMessage)
        .filter(m -> m.contains(key))
        .toList();
  }

  @Test
  @DisplayName(
      "SC-GW-028 — une ligne INFO par clé changée, avec l'ancienne et la nouvelle valeur, et rien pour les autres")
  void oneInfoLinePerChangedKey() {
    String identity = FIX.hostPort("BOARD_T4_UPSTREAM");
    String board = FIX.hostPort("BOARD_T5_UPSTREAM");
    Map<String, String> next = Map.of("IDENTITY_UPSTREAM", identity, "BOARD_T2_UPSTREAM", board);

    try (LogCapture logs = new LogCapture()) {
      FIX.writeUpstreams(next);

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(infoLines(logs, "IDENTITY_UPSTREAM")).hasSize(1);
            assertThat(infoLines(logs, "BOARD_T2_UPSTREAM")).hasSize(1);
          });
      FIX.writeUpstreams(next);
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> {
            assertThat(infoLines(logs, "IDENTITY_UPSTREAM")).hasSize(1);
            assertThat(infoLines(logs, "BOARD_T1_UPSTREAM")).isEmpty();
          });
      assertThat(infoLines(logs, "IDENTITY_UPSTREAM").getFirst())
          .containsSubsequence(FIX.hostPort("IDENTITY_UPSTREAM"), identity);
      assertThat(infoLines(logs, "BOARD_T2_UPSTREAM").getFirst())
          .containsSubsequence(FIX.hostPort("BOARD_T2_UPSTREAM"), board);
    }
  }

  @Test
  @DisplayName("SC-GW-028 — une valeur invalide n'écrit aucune ligne de changement")
  void invalidValueIsNotReportedAsAChange() {
    try (LogCapture logs = new LogCapture()) {
      FIX.writeUpstreams(Map.of("IDENTITY_UPSTREAM", "PAS VALIDE MARKER-77"));

      await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(logs.events()).anyMatch(e -> e.getLevel() == Level.WARN));
      assertThat(infoLines(logs, "MARKER-77")).isEmpty();
      assertThat(infoLines(logs, "IDENTITY_UPSTREAM")).isEmpty();
    }
  }
}
