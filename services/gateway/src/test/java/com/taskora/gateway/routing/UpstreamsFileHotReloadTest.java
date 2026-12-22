package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-001 / DP-GW-3 — les amonts viennent d'un fichier au format de taskora-upstream, relu à
 * chaud (GATEWAY_UPSTREAMS_POLL, 100 ms en test). Valeur invalide ou fichier absent : dernière
 * valeur valide conservée, ligne WARN sans contenu du fichier (G-ADR-3).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UpstreamsFileHotReloadTest {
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
    awaitServedBy("/api/me", "IDENTITY_UPSTREAM");
    awaitServedBy("/api/cards/1", "BOARD_T2_UPSTREAM");
  }

  private String servedBy(String path) {
    RawHttp.Response r = RawHttp.send(port, "GET", path, FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  private void awaitServedBy(String path, String key) {
    await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .untilAsserted(() -> assertThat(servedBy(path)).isEqualTo(key));
  }

  @Test
  @DisplayName("SC-GW-001 — un changement du fichier d'amonts est pris en compte sans redémarrage")
  void changeIsPickedUpAtRuntime() {
    assertThat(servedBy("/api/me")).isEqualTo("IDENTITY_UPSTREAM");

    FIX.writeUpstreams(Map.of("IDENTITY_UPSTREAM", FIX.hostPort("BOARD_T4_UPSTREAM")));

    awaitServedBy("/api/me", "BOARD_T4_UPSTREAM");
    assertThat(servedBy("/api/boards"))
        .as("les autres clés ne bougent pas")
        .isEqualTo("BOARD_T1_UPSTREAM");
  }

  @Test
  @DisplayName(
      "SC-GW-001 — valeur hors format : dernière valeur valide gardée, WARN sans contenu du fichier")
  void invalidValueKeepsLastValid() {
    FIX.writeUpstreams(Map.of("IDENTITY_UPSTREAM", FIX.hostPort("BOARD_T4_UPSTREAM")));
    awaitServedBy("/api/me", "BOARD_T4_UPSTREAM");
    String marker = "EVIL VALUE;rm -rf MARKER-4242";

    try (LogCapture logs = new LogCapture()) {
      FIX.writeUpstreams(Map.of("IDENTITY_UPSTREAM", marker));

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertThat(logs.events()).anyMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN)));
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(servedBy("/api/me")).isEqualTo("BOARD_T4_UPSTREAM"));
      assertThat(logs.all()).doesNotContain("MARKER-4242").doesNotContain("rm -rf");
    }
  }

  @Test
  @DisplayName("SC-GW-001 — fichier supprimé : dernière valeur valide gardée ; recréé : relu")
  void missingFileKeepsLastValidThenRecovers() {
    FIX.writeUpstreams(Map.of("IDENTITY_UPSTREAM", FIX.hostPort("BOARD_T4_UPSTREAM")));
    awaitServedBy("/api/me", "BOARD_T4_UPSTREAM");

    FIX.deleteUpstreamsFile();
    await()
        .during(Duration.ofSeconds(1))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> assertThat(servedBy("/api/me")).isEqualTo("BOARD_T4_UPSTREAM"));

    FIX.writeUpstreams(Map.of("IDENTITY_UPSTREAM", FIX.hostPort("NOTIFICATION_T2_UPSTREAM")));
    awaitServedBy("/api/me", "NOTIFICATION_T2_UPSTREAM");
  }

  @Test
  @DisplayName(
      "SC-GW-001 — une valeur invalide pour une clé n'affecte pas les autres clés du même fichier")
  void invalidValueDoesNotAffectOtherKeys() {
    FIX.writeUpstreams(
        Map.of(
            "IDENTITY_UPSTREAM",
            "pas un hôte",
            "BOARD_T2_UPSTREAM",
            FIX.hostPort("BOARD_T5_UPSTREAM")));

    awaitServedBy("/api/cards/1", "BOARD_T5_UPSTREAM");
    assertThat(servedBy("/api/boards")).isEqualTo("BOARD_T1_UPSTREAM");
  }
}
