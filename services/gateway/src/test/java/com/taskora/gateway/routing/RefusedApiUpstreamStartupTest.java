package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.GatewayApplication;
import com.taskora.gateway.application.port.out.UpstreamSettingsSource;
import com.taskora.gateway.support.GatewayFixture;
import com.taskora.gateway.support.JavaServices;
import com.taskora.gateway.support.RawHttp;
import com.taskora.gateway.support.RouteSamples;
import com.taskora.gateway.support.TargetRecorder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * SC-RETRAIT-011 — démarrage de la gateway complète sur un fichier ancien qui porte {@code api:80}
 * : la route de la clé refusée part vers le service Java, jamais vers « api ».
 */
class RefusedApiUpstreamStartupTest {
  private static final GatewayFixture FIX = GatewayFixture.create(Map.of());

  @TempDir Path dir;

  /** Une clé refusée à la fois, puis toutes ensemble. */
  static Stream<List<String>> refusedKeys() {
    return Stream.concat(
        GatewayFixture.KEYS.stream().map(List::of), Stream.of(GatewayFixture.KEYS));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("refusedKeys")
  @DisplayName("SC-RETRAIT-011 — api:80 au démarrage : prête, service Java, jamais « api »")
  void startupNeverSendsToApi(List<String> refused) throws IOException {
    Map<String, String> overrides = new java.util.HashMap<>();
    refused.forEach(key -> overrides.put(key, "api:80"));
    // Le remplacement de toutes les clés ne doit pas dépendre de WireMock.
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, FIX.upstreamsContent(overrides));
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
      TargetRecorder recorder = context.getBean(TargetRecorder.class);
      UpstreamSettingsSource source = context.getBean(UpstreamSettingsSource.class);

      assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
      for (String key : refused) {
        assertThat(source.current().hostPort(JavaServices.family(key)))
            .as(key)
            .isEqualTo(JavaServices.forKey(key));
        String sample = RouteSamples.BY_KEY.get(key);
        if (sample != null) {
          String[] call = sample.split(" ");
          recorder.clear();

          RawHttp.Response r =
              RawHttp.send(port, call[0], call[1], FIX.bearer("camille@exemple.fr"));

          assertThat(recorder.targets()).as(sample).containsExactly(JavaServices.forKey(key));
          assertThat(r.status()).as(sample).isEqualTo(200);
        }
      }
      assertThat(FIX.totalHits()).isZero();
    }
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"api:080", "api:0080"})
  @DisplayName("SC-RETRAIT-011 — api:080 et api:0080 au démarrage : service Java, jamais amont")
  void startupNeverSendsToAnEquivalentSpelling(String value) throws IOException {
    Map<String, String> overrides = new java.util.HashMap<>();
    GatewayFixture.KEYS.forEach(key -> overrides.put(key, value));
    Path file = dir.resolve("upstreams.conf");
    Files.writeString(file, FIX.upstreamsContent(overrides));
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
      TargetRecorder recorder = context.getBean(TargetRecorder.class);
      UpstreamSettingsSource source = context.getBean(UpstreamSettingsSource.class);

      assertThat(RawHttp.send(port, "GET", "/actuator/health").status()).isEqualTo(200);
      for (String key : GatewayFixture.KEYS) {
        assertThat(source.current().hostPort(JavaServices.family(key)))
            .as(key)
            .isEqualTo(JavaServices.forKey(key));
        String sample = RouteSamples.BY_KEY.get(key);
        if (sample != null) {
          String[] call = sample.split(" ");
          recorder.clear();

          RawHttp.Response r =
              RawHttp.send(port, call[0], call[1], FIX.bearer("camille@exemple.fr"));

          assertThat(recorder.targets()).as(sample).containsExactly(JavaServices.forKey(key));
          assertThat(r.status()).as(sample).isEqualTo(200);
        }
      }
      assertThat(FIX.totalHits()).isZero();
    }
  }
}
