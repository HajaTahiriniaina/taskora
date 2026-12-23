package com.taskora.imports.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** SC-IMPORT-025 : codes et fichier d'état de {@code --import.verify}, sans processus ni base. */
class VerifyCommandRunnerTest {
  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  private final Map<String, Long> counters = new LinkedHashMap<>(Map.of("a", 2L));

  @TempDir Path tmp;

  private int run(boolean baseline, Path file) {
    bytes.reset();
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    return new VerifyCommandRunner(() -> counters, out).run(baseline, file.toString());
  }

  private String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  private Path state() {
    return tmp.resolve("etat.json");
  }

  @Test
  @DisplayName("SC-IMPORT-025 baseline : état versionné, sortie nom=nombre, aucun fichier voisin")
  void baseline() throws IOException {
    Files.writeString(state(), "ancien contenu");

    assertThat(run(true, state())).isZero();

    assertThat(output().lines()).containsExactly("a=2");
    assertThat(JsonMapper.builder().build().readTree(Files.readString(state())))
        .isEqualTo(JsonMapper.builder().build().readTree("{\"version\":1,\"counters\":{\"a\":2}}"));
    try (var files = Files.list(tmp)) {
      assertThat(files).containsExactly(state());
    }
  }

  @Test
  @DisplayName("SC-IMPORT-025 check : égal ou en baisse code 0, en hausse code 2, état inchangé")
  void check() throws IOException {
    run(true, state());
    String reference = Files.readString(state());

    assertThat(run(false, state())).isZero();
    counters.put("a", 1L);
    assertThat(run(false, state())).isZero();
    counters.put("a", 3L);
    assertThat(run(false, state())).isEqualTo(2);

    assertThat(output().lines()).containsExactly("a=3");
    assertThat(Files.readString(state())).isEqualTo(reference);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "pas du JSON",
        "{\"counters\":{\"a\":2}}",
        "{\"version\":2,\"counters\":{\"a\":2}}",
        "{\"version\":1}",
        "{\"version\":1,\"counters\":[2]}",
        "{\"version\":1,\"counters\":{\"a\":\"2\"}}",
        "{\"version\":1,\"counters\":{\"a\":2.5}}",
        "{\"version\":1,\"counters\":{\"autre\":9}}"
      })
  @DisplayName("SC-IMPORT-025 check : état illisible ou incomplet, code 1 et jamais un faux vert")
  void unusableState(String content) throws IOException {
    Files.writeString(state(), content);

    assertThat(run(false, state())).isEqualTo(1);

    assertThat(output()).contains("import.verify : erreur technique (").doesNotContain(content);
  }

  @Test
  @DisplayName("SC-IMPORT-025 erreur des compteurs : code 1, sans message, aucun état écrit")
  void countersFail() {
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    VerifyCommandRunner runner =
        new VerifyCommandRunner(
            () -> {
              throw new IllegalStateException("valeur-a-ne-pas-ecrire");
            },
            out);

    assertThat(runner.run(true, state().toString())).isEqualTo(1);

    assertThat(output().strip())
        .isEqualTo("import.verify : erreur technique (IllegalStateException)");
    assertThat(state()).doesNotExist();
  }
}
