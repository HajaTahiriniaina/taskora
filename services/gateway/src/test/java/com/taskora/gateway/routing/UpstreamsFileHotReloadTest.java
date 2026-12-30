package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.UpstreamsFiles;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-001 / DP-GW-3 — le fichier au format de taskora-upstream est relu à chaud
 * (GATEWAY_UPSTREAMS_POLL, 100 ms en test). Valeur invalide ou fichier absent : dernier état gardé,
 * ligne WARN sans contenu du fichier (G-ADR-3). Le routage ne dépend pas du fichier.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UpstreamsFileHotReloadTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired UpstreamsFileSource source;

  @BeforeEach
  void reset() {
    FIX.resetAll();
    FIX.writeUpstreams();
    awaitLimit(false);
  }

  private void awaitLimit(boolean on) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(source.isOn()).isEqualTo(on));
  }

  private String servedBy(String path) {
    RawHttp.Response r = RawHttp.send(port, "GET", path, FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  private void turnOn() {
    FIX.writeRaw(UpstreamsFiles.newFormat("on"));
    awaitLimit(true);
  }

  @Test
  @DisplayName("SC-GW-001 — un changement du fichier d'amonts est pris en compte sans redémarrage")
  void changeIsPickedUpAtRuntime() {
    turnOn();
    assertThat(servedBy("/api/me")).isEqualTo("IDENTITY");
    assertThat(servedBy("/api/boards")).isEqualTo("BOARD");

    FIX.writeUpstreams();

    awaitLimit(false);
  }

  @Test
  @DisplayName(
      "SC-GW-001 — valeur hors format : dernière valeur valide gardée, WARN sans contenu du fichier")
  void invalidValueKeepsLastValid() {
    turnOn();
    String marker = "EVIL VALUE;rm -rf MARKER-4242";

    try (LogCapture logs = new LogCapture()) {
      FIX.writeRaw(UpstreamsFiles.newFormat(marker));

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertThat(logs.events()).anyMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN)));
      await()
          .during(Duration.ofSeconds(1))
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(source.isOn()).isTrue());
      assertThat(servedBy("/api/me")).isEqualTo("IDENTITY");
      assertThat(logs.all()).doesNotContain("MARKER-4242").doesNotContain("rm -rf");
    }
  }

  @Test
  @DisplayName("SC-GW-001 — fichier supprimé : dernier état gardé ; recréé : relu")
  void missingFileKeepsLastValidThenRecovers() {
    turnOn();

    FIX.deleteUpstreamsFile();
    await()
        .during(Duration.ofSeconds(1))
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          assertThat(source.loaded()).isTrue();
          assertThat(source.isOn()).isTrue();
          assertThat(servedBy("/api/me")).isEqualTo("IDENTITY");
        });

    FIX.writeUpstreams();
    awaitLimit(false);
  }

  @Test
  @DisplayName(
      "SC-GW-001 — une clé de tranche invalide n'affecte ni la limite du même fichier ni le routage")
  void invalidSliceValueDoesNotAffectTheRest() {
    FIX.writeRaw(UpstreamsFiles.oldFormat("on", v -> UpstreamsFiles.line(v, "pas un hôte")));

    awaitLimit(true);
    assertThat(servedBy("/api/me")).isEqualTo("IDENTITY");
    assertThat(servedBy("/api/cards/1")).isEqualTo("BOARD");
  }
}
