package com.taskora.attachment.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.port.out.StoredObject;
import com.taskora.attachment.application.service.ListStoredFilesService;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-ATTACH-070 — format de la liste (contrat commun avec board-service) et échecs. */
class StorageListRunnerTest {
  /** Contrat commun, lu aussi par {@code StoredFilesListTest} de board-service. */
  private static final Path CONTRACT =
      Path.of("../../docs/contracts/fixtures/stored-files/liste.txt");

  private static final Instant NOW = Instant.parse("2026-12-31T10:00:00Z");
  private static final Instant OLD = Instant.parse("2026-06-01T00:00:00Z");

  private final ObjectStoragePort storage = mock(ObjectStoragePort.class);
  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final ByteArrayOutputStream err = new ByteArrayOutputStream();

  private void stored(List<String> keys, RuntimeException failure) {
    doAnswer(
            i -> {
              Consumer<StoredObject> consumer = i.getArgument(0);
              keys.forEach(k -> consumer.accept(new StoredObject(k, OLD)));
              if (failure != null) {
                throw failure;
              }
              return null;
            })
        .when(storage)
        .list(any());
  }

  private int run(OutputStream target) {
    ListStoredFilesService service =
        new ListStoredFilesService(storage, Clock.fixed(NOW, ZoneOffset.UTC));
    return new StorageListRunner(
            service,
            new PrintStream(target, true, StandardCharsets.UTF_8),
            new PrintStream(err, true, StandardCharsets.UTF_8))
        .run();
  }

  @Test
  @DisplayName("SC-ATTACH-070 — sortie identique, octet pour octet, au contrat commun")
  void contract() throws IOException {
    List<String> lines = Files.readAllLines(CONTRACT);
    stored(lines.subList(0, lines.size() - 1), null);
    assertThat(run(out)).isZero();
    assertThat(out.toByteArray()).isEqualTo(Files.readAllBytes(CONTRACT));
  }

  @Test
  @DisplayName("SC-ATTACH-070 — aucun fichier : ligne de fin seule, code 0")
  void empty() {
    stored(List.of(), null);
    assertThat(run(out)).isZero();
    assertThat(out).hasToString("fin 0\n");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-070 — stockage en panne en cours de liste : code 1, pas de ligne de fin, aucune clé sur l'erreur standard")
  void failureLeavesNoFooter() throws IOException {
    String key = Files.readAllLines(CONTRACT).getFirst();
    stored(List.of(key), new StorageUnavailableException("list", 0, "AccessDenied", null));
    assertThat(run(out)).isEqualTo(1);
    assertThat(out.toString(StandardCharsets.UTF_8)).doesNotContain("fin");
    assertThat(err.toString(StandardCharsets.UTF_8)).contains("AccessDenied").doesNotContain(key);
  }

  @Test
  @DisplayName("SC-ATTACH-070 — erreur inattendue : code 1, sans message ni clé")
  void unexpectedFailure() {
    stored(List.of(), new IllegalStateException("détail-interne"));
    assertThat(run(out)).isEqualTo(1);
    assertThat(out.size()).isZero();
    assertThat(err.toString(StandardCharsets.UTF_8))
        .contains("Échec")
        .doesNotContain("détail-interne");
  }

  @Test
  @DisplayName("SC-ATTACH-070 — lecteur parti (tube fermé) : code 1")
  void brokenPipe() throws IOException {
    stored(List.of(Files.readAllLines(CONTRACT).getFirst()), null);
    OutputStream closed =
        new OutputStream() {
          @Override
          public void write(int b) throws IOException {
            throw new IOException("Broken pipe");
          }
        };
    assertThat(run(closed)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-ATTACH-070 — détection de l'option dans les arguments de main")
  void flagDetection() {
    assertThat(StorageListRunner.requested("--x=y", "--attachment.storage-list")).isTrue();
    assertThat(StorageListRunner.requested("--attachment.storage-check")).isFalse();
    assertThat(StorageListRunner.requested()).isFalse();
  }
}
