package com.taskora.attachment.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.DefaultApplicationArguments;

/**
 * Revue T2 m4 — tâche de démarrage de {@link WebConfig}, jouée sans contexte Spring : les fichiers
 * temporaires du service de plus d'une heure sont supprimés, les autres conservés.
 */
class TemporaryFilePurgeTest {
  private final Path directory =
      Path.of(System.getProperty("java.io.tmpdir"), "taskora-attachment-tmp");
  private final List<Path> created = new ArrayList<>();

  @AfterEach
  void clean() throws IOException {
    for (Path file : created) {
      Files.deleteIfExists(file);
    }
  }

  private Path file(String prefix, String suffix, Duration age) throws IOException {
    Files.createDirectories(directory);
    Path file = Files.write(directory.resolve(prefix + UUID.randomUUID() + suffix), new byte[] {1});
    created.add(file);
    Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
    return file;
  }

  private static void startUp() throws Exception {
    new WebConfig().temporaryFilePurge().run(new DefaultApplicationArguments());
  }

  @ParameterizedTest
  @CsvSource({"taskora-upload-, .part", "taskora-thumb-, .webp"})
  @DisplayName("SC-ATTACH-052 — au démarrage, un fichier temporaire du service de 2 h est supprimé")
  void oldFileIsDeleted(String prefix, String suffix) throws Exception {
    Path old = file(prefix, suffix, Duration.ofHours(2));
    startUp();
    assertThat(old).doesNotExist();
  }

  @ParameterizedTest
  @CsvSource({"taskora-upload-, .part", "taskora-thumb-, .webp"})
  @DisplayName(
      "SC-ATTACH-052 — au démarrage, un fichier temporaire du service de 10 min (envoi possible en cours) est conservé")
  void recentFileIsKept(String prefix, String suffix) throws Exception {
    Path recent = file(prefix, suffix, Duration.ofMinutes(10));
    startUp();
    assertThat(recent).exists();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-052 — au démarrage, un fichier ancien qui n'est pas du service est conservé")
  void foreignFileIsKept() throws Exception {
    Path foreign = file("autre-", ".dat", Duration.ofHours(2));
    startUp();
    assertThat(foreign).exists();
  }
}
