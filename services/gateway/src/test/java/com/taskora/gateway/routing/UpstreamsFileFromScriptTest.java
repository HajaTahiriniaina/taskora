package com.taskora.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.taskora.gateway.adapter.out.upstreams.UpstreamsFileSource;
import com.taskora.gateway.support.LogCapture;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-GW-019 — fichier nominal : celui qu'écrit réellement {@code frontend/docker/taskora-upstream}
 * (exécuté ici par {@code init}, sans nginx), clé inconnue de la gateway comprise ({@code
 * TRASH_PURGE_OWNER}). Le gel retiré ({@code IDENTITY_WRITE_FREEZE}), encore posé dans
 * l'environnement, n'est pas écrit.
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

  @ParameterizedTest(name = "gel {0}, purge {1}, limite {2}")
  @CsvSource({"off, board, off", "on, none, on"})
  @DisplayName(
      "SC-GW-019, SC-RETRAIT-011 — fichier écrit par taskora-upstream : chargé, limite suivie, aucun WARN")
  void fileWrittenByTheScriptIsValid(String freeze, String purge, String limit)
      throws IOException, InterruptedException {
    ProcessBuilder builder = new ProcessBuilder("sh", script().toString(), "init");
    builder
        .environment()
        .keySet()
        .removeIf(k ->
            k.contains("UPSTREAM")
                || k.startsWith("TRASH_")
                || k.startsWith("IDENTITY_")
                || k.startsWith("GATEWAY_"));
    builder
        .environment()
        .putAll(
            Map.of(
                "IDENTITY_WRITE_FREEZE", freeze,
                "TRASH_PURGE_OWNER", purge,
                "GATEWAY_LOGIN_LIMIT", limit,
                "UPSTREAMS_DIR", dir.toString()));
    builder.redirectErrorStream(true).redirectOutput(dir.resolve("init.log").toFile());
    Process process = builder.start();
    assertThat(process.waitFor(Duration.ofSeconds(30))).isTrue();
    assertThat(process.exitValue()).as(Files.readString(dir.resolve("init.log"))).isZero();

    assertThat(Files.readString(dir.resolve("upstreams.conf")))
        .doesNotContain("identity_write_freeze");

    try (LogCapture logs = new LogCapture();
        UpstreamsFileSource source =
            UpstreamsFileSource.watch(dir.resolve("upstreams.conf"), Duration.ofMillis(50))) {
      assertThat(source.loaded()).isTrue();
      assertThat(source.isOn()).isEqualTo("on".equals(limit));
      assertThat(
              logs.events().stream()
                  .filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                  .map(ILoggingEvent::getFormattedMessage))
          .isEmpty();
    }
  }
}
