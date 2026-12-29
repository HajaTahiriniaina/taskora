package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.application.port.out.UpstreamSettingsSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.JavaServices;
import com.taskora.gateway.support.LogCapture;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RouteSamples;
import com.taskora.gateway.support.TargetRecorder;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-RETRAIT-011 — à chaud : nominal, puis {@code api:80} (service Java, pas la valeur précédente,
 * et WARN), puis corrigé.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TargetRecorder.class)
class RefusedApiUpstreamReloadTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());
  private static final Duration LIMIT = Duration.ofSeconds(5);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    FIX.register(registry);
  }

  @LocalServerPort int port;
  @Autowired TargetRecorder recorder;
  @Autowired UpstreamSettingsSource source;

  static Stream<String> keys() {
    return GatewayFixture.KEYS.stream();
  }

  @BeforeEach
  void nominal() {
    FIX.resetAll();
    FIX.writeUpstreams(Map.of());
    await()
        .atMost(LIMIT)
        .untilAsserted(() -> {
          for (String key : GatewayFixture.KEYS) {
            assertThat(source.current().hostPort(JavaServices.family(key)))
                .isEqualTo(FIX.hostPort(key));
          }
        });
    recorder.clear();
  }

  private String served(String key) {
    String[] call = RouteSamples.BY_KEY.get(key).split(" ");
    RawHttp.Response r = RawHttp.send(port, call[0], call[1], FIX.bearer("camille@exemple.fr"));
    return r.status() == 200 ? r.bodyText() : "HTTP " + r.status();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("keys")
  @DisplayName("SC-RETRAIT-011 — nominal → api:80 → corrigé, sans jamais appeler « api »")
  void reloadRefusesApiThenTakesTheCorrection(String key) {
    boolean hasRoute = RouteSamples.BY_KEY.containsKey(key);
    if (hasRoute) {
      assertThat(served(key)).isEqualTo(key);
    }

    try (LogCapture logs = new LogCapture()) {
      FIX.writeUpstreams(Map.of(key, "api:80"));

      await()
          .atMost(LIMIT)
          .untilAsserted(() -> {
            assertThat(source.current().hostPort(JavaServices.family(key)))
                .isEqualTo(JavaServices.forKey(key));
            assertThat(logs.events())
                .anyMatch(e ->
                    e.getLevel() == Level.WARN
                        && e.getFormattedMessage().contains(key)
                        && e.getFormattedMessage().contains("api:80")
                        && e.getFormattedMessage().contains(JavaServices.forKey(key)));
          });
      if (hasRoute) {
        assertThat(served(key)).isEqualTo(JavaServices.forKey(key));
      }
    }

    FIX.writeUpstreams(Map.of());

    await()
        .atMost(LIMIT)
        .untilAsserted(() ->
            assertThat(source.current().hostPort(JavaServices.family(key)))
                .isEqualTo(FIX.hostPort(key)));
    if (hasRoute) {
      assertThat(served(key)).isEqualTo(key);
    }
    assertThat(recorder.targets()).doesNotContain("api:80");
  }

  static Stream<Arguments> equivalentSpellings() {
    return keys().flatMap(key -> Stream.of("api:080", "api:0080").map(v -> Arguments.of(key, v)));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("equivalentSpellings")
  @DisplayName("SC-RETRAIT-011 — à chaud, api:080 et api:0080 refusés comme api:80, jamais amont")
  void reloadRefusesEquivalentSpellings(String key, String value) {
    boolean hasRoute = RouteSamples.BY_KEY.containsKey(key);

    try (LogCapture logs = new LogCapture()) {
      FIX.writeUpstreams(Map.of(key, value));

      await()
          .atMost(LIMIT)
          .untilAsserted(() -> {
            assertThat(source.current().hostPort(JavaServices.family(key)))
                .isEqualTo(JavaServices.forKey(key));
            assertThat(logs.events())
                .anyMatch(e ->
                    e.getLevel() == Level.WARN
                        && e.getFormattedMessage().contains(key)
                        && e.getFormattedMessage().contains(value)
                        && e.getFormattedMessage().contains(JavaServices.forKey(key)));
          });
      if (hasRoute) {
        assertThat(served(key)).isEqualTo(JavaServices.forKey(key));
      }
    }
    assertThat(recorder.targets()).doesNotContain(value);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"api:8080", "api-bis:80", "board-api:80"})
  @DisplayName("SC-RETRAIT-011 — contre-exemples : pris normalement à chaud")
  void reloadTakesNeighbouringValues(String value) {
    FIX.writeUpstreams(Map.of("BOARD_T1_UPSTREAM", value));

    await()
        .atMost(LIMIT)
        .untilAsserted(() ->
            assertThat(source.current().hostPort(JavaServices.family("BOARD_T1_UPSTREAM")))
                .isEqualTo(value));
    assertThat(served("BOARD_T1_UPSTREAM")).isEqualTo(value);
  }
}
