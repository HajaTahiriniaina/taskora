package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.domain.routing.Family;
import com.taskora.gateway.support.LogCapture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-GW-019 — fichier nominal : celui qu'écrit réellement {@code frontend/docker/taskora-upstream}
 * (exécuté ici par {@code init}, sans nginx), clés inconnues de la gateway comprises ({@code
 * IDENTITY_WRITE_FREEZE}, {@code TRASH_PURGE_OWNER}).
 */
class UpstreamsFileFromScriptTest {
  @TempDir Path dir;

  private static Path script() {
    Path current = Path.of("").toAbsolutePath();
    while (current != null) {
      Path candidate = current.resolve("frontend/docker/taskora-upstream");
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
      current = current.getParent();
    }
    throw new IllegalStateException("frontend/docker/taskora-upstream introuvable");
  }

  /** Environnement de {@code init} : toutes les tranches commutées. */
  private static Map<String, String> switched() {
    Map<String, String> env = new HashMap<>();
    for (Family family : Family.values()) {
      if (family != Family.DEFAULT) {
        String service =
            family.name().replaceAll("_T[0-9]+$", "").toLowerCase(java.util.Locale.ROOT);
        env.put(family.key(), service + ":8080");
      }
    }
    env.put("IDENTITY_WRITE_FREEZE", "on");
    env.put("TRASH_PURGE_OWNER", "board");
    return env;
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"valeurs par défaut", "tout commuté"})
  @DisplayName("SC-GW-019 — fichier écrit par taskora-upstream : chargé entier, sans WARN")
  void fileWrittenByTheScriptIsValid(String state) throws IOException, InterruptedException {
    Map<String, String> values = "tout commuté".equals(state) ? switched() : Map.of();
    ProcessBuilder builder = new ProcessBuilder("sh", script().toString(), "init");
    builder.environment().keySet().removeIf(k -> k.contains("UPSTREAM") || k.startsWith("TRASH_"));
    builder.environment().remove("IDENTITY_WRITE_FREEZE");
    builder.environment().putAll(values);
    builder.environment().put("UPSTREAMS_DIR", dir.toString());
    builder.redirectErrorStream(true).redirectOutput(dir.resolve("init.log").toFile());
    Process process = builder.start();
    assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
    assertThat(process.exitValue()).as(Files.readString(dir.resolve("init.log"))).isZero();

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source =
            UpstreamsFileSource.watch(dir.resolve("upstreams.conf"), Duration.ofMillis(50))) {
      assertThat(source.loaded()).isTrue();
      for (Family family : Family.values()) {
        if (family != Family.DEFAULT) {
          assertThat(source.current().hostPort(family))
              .as(family.key())
              .isEqualTo(values.getOrDefault(family.key(), "api:80"));
        }
      }
      assertThat(logs.events()).noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN));
    }
  }
}
