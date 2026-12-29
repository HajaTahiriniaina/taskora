package com.taskora.gateway.routing;

import static com.taskora.gateway.support.GatewayAnswers.UNAVAILABLE;
import static com.taskora.gateway.support.GatewayAnswers.assertHealthy;
import static com.taskora.gateway.support.GatewayAnswers.assertNotFound;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.taskora.gateway.GatewayApplication;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.TargetRecorder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-RETRAIT-009 — amonts jamais lus : 503 sur /api/health comme sur toute route sans service, puis
 * les réponses de la gateway dès que le fichier devient lisible, sans redémarrage.
 */
class HealthBeforeFirstReadTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @TempDir Path dir;

  @Test
  @DisplayName(
      "SC-RETRAIT-009 — démarrage sans fichier : 503 (santé, route inconnue, /api/internal/x), puis 200 et 404")
  void unavailableUntilTheFileIsRead() throws IOException {
    Path file = dir.resolve("upstreams.conf");
    FIX.resetAll();

    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(GatewayApplication.class, TargetRecorder.class)
            .web(WebApplicationType.REACTIVE)
            .run(
                "--server.port=0",
                "--server.address=127.0.0.1",
                "--GATEWAY_UPSTREAMS_FILE=" + file,
                "--GATEWAY_UPSTREAMS_POLL=100ms",
                "--JWT_PUBLIC_KEY_PATH=" + FIX.publicKeyFile)) {
      int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
      String bearer = FIX.bearer("camille@exemple.fr");

      for (String target : new String[] {"/api/health", "/api/inconnu", "/api/internal/x"}) {
        for (RawHttp.Response r :
            new RawHttp.Response[] {
              RawHttp.send(port, "GET", target), RawHttp.send(port, "GET", target, bearer)
            }) {
          assertThat(r.status()).as(target).isEqualTo(503);
          assertThat(r.bodyText()).as(target).isEqualTo(UNAVAILABLE);
        }
      }
      assertThat(RawHttp.send(port, "HEAD", "/api/health").status()).isEqualTo(503);

      Files.writeString(file, FIX.upstreamsContent(Map.of()));

      await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(() ->
              assertHealthy(RawHttp.send(port, "GET", "/api/health"), "GET", "après lecture"));
      assertNotFound(RawHttp.send(port, "GET", "/api/inconnu", bearer), "GET", "inconnu");
      assertNotFound(RawHttp.send(port, "GET", "/api/internal/x", bearer), "GET", "internal");
      assertThat(context.getBean(TargetRecorder.class).targets()).isEmpty();
      assertThat(FIX.totalHits()).isZero();
    }
  }
}
