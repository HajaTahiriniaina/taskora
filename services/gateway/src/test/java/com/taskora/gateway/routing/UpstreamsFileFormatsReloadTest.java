package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.JavaServices;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RouteSamples;
import com.taskora.gateway.support.TargetRecorder;
import com.taskora.gateway.support.UpstreamsFiles;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-GW-001, SC-GW-019, SC-RETRAIT-011 — à chaud, ancien → nouveau → ancien : toujours prête, mêmes
 * cibles (adresses d'application.yml), aucun WARN, {@code GATEWAY_LOGIN_LIMIT} suivie à chaque
 * étape.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class UpstreamsFileFormatsReloadTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.registerWithDefaultAddresses(registry);
  }

  @LocalServerPort int port;
  @Autowired TargetRecorder recorder;
  @Autowired UpstreamsFileSource source;

  @BeforeEach
  void nominal() {
    FIX.resetAll();
    FIX.writeUpstreams();
    awaitLimit(false);
  }

  private void awaitLimit(boolean on) {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(source.isOn()).isEqualTo(on));
  }

  private void assertServing(String step) {
    assertThat(source.loaded()).as(step).isTrue();
    assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).as(step).isEqualTo(200);
    for (RouteSamples.Sample sample : RouteSamples.ALL) {
      recorder.clear();

      RawHttp.Response r =
          RawHttp.send(port, sample.method(), sample.path(), FIX.bearer("camille@exemple.fr"));

      assertThat(r.status()).as("%s : %s", step, sample.request()).isEqualTo(200);
      assertThat(recorder.targets())
          .as("%s : %s", step, sample.request())
          .containsExactly(JavaServices.address(sample.service()));
    }
  }

  static Stream<Arguments> oldFiles() {
    return Stream.of(
        old("clés valides", v -> UpstreamsFiles.line(v, UpstreamsFiles.serviceOf(v))),
        old("autre adresse valide", v -> UpstreamsFiles.line(v, "board-bis:8080")),
        old("api:80", v -> UpstreamsFiles.line(v, "api:80")),
        old("api:080", v -> UpstreamsFiles.line(v, "api:080")),
        old("hors format", v -> UpstreamsFiles.line(v, "MARQUEUR 4242;rm")),
        old("illisibles", "map \"\" $%s { default api:80 }"::formatted),
        old(
            "absentes sauf une",
            v -> "upstream_identity".equals(v) ? UpstreamsFiles.line(v, "api:80") : ""));
  }

  private static Arguments old(String label, java.util.function.UnaryOperator<String> slice) {
    return Arguments.of(label, slice);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("oldFiles")
  @DisplayName(
      "SC-GW-001, SC-GW-019, SC-RETRAIT-011 — ancien → nouveau → ancien à chaud : prête, mêmes cibles,"
          + " aucun WARN, limite suivie")
  void switchingFormatsIsSilent(String label, java.util.function.UnaryOperator<String> slice) {
    try (LogCapture logs = new LogCapture()) {
      FIX.writeRaw(UpstreamsFiles.oldFormat("on", slice));
      awaitLimit(true);
      assertServing("ancien");

      FIX.writeRaw(UpstreamsFiles.newFormat("off"));
      awaitLimit(false);
      assertServing("nouveau");

      FIX.writeRaw(UpstreamsFiles.newFormat("on"));
      awaitLimit(true);
      FIX.writeRaw(UpstreamsFiles.oldFormat("off", slice));
      awaitLimit(false);
      assertServing("retour à l'ancien");

      assertThat(
              logs.events().stream()
                  .filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                  .filter(e -> e.getLoggerName().startsWith("com.taskora.gateway"))
                  .map(ILoggingEvent::getFormattedMessage))
          .isEmpty();
      assertThat(logs.all()).doesNotContain("MARQUEUR 4242");
    }
  }
}
