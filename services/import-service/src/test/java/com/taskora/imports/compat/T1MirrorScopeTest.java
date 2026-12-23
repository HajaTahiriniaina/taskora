package com.taskora.imports.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.compat.T1MirrorSeed.Case;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-019 — périmètre du miroir de T1 (sans pile : le corpus est symbolique). */
@Tag("compat")
class T1MirrorScopeTest {
  private static final List<Case> CORPUS = T1MirrorSeed.corpus();

  private static Set<String> exercised() {
    return CORPUS.stream()
        .filter(c -> !c.compared())
        .map(Case::divergence)
        .collect(Collectors.toSet());
  }

  private static Set<String> labels() {
    return CORPUS.stream().map(Case::label).collect(Collectors.toSet());
  }

  @Test
  @DisplayName("SC-IMPORT-019 la liste des divergences est celle de l'ordre de travail §4.3")
  void closedList() {
    assertThat(T1MirrorSeed.INTENTIONAL_DIVERGENCES)
        .containsExactly("EI2", "EI3", "EI7", "ID1", "ID3", "ID4", "ID5", "ID6", "ID7", "ID8");
  }

  @Test
  @DisplayName("SC-IMPORT-019 chaque divergence est exercée ou prouvée par un test nommé")
  void everyDivergenceIsAttached() {
    Set<String> elsewhere = T1MirrorSeed.PROVEN_ELSEWHERE.keySet();
    assertThat(exercised()).doesNotContainAnyElementsOf(elsewhere);
    assertThat(Stream.concat(exercised().stream(), elsewhere.stream()))
        .containsExactlyInAnyOrderElementsOf(T1MirrorSeed.INTENTIONAL_DIVERGENCES);
  }

  @Test
  @DisplayName("SC-IMPORT-019 les preuves citées existent et nomment leur divergence")
  void proofsExist() throws ClassNotFoundException {
    for (var proof : T1MirrorSeed.PROVEN_ELSEWHERE.entrySet()) {
      Class<?> type = Class.forName(proof.getValue(), false, getClass().getClassLoader());
      assertThat(
              Arrays.stream(type.getDeclaredMethods())
                  .map(m -> m.getAnnotation(DisplayName.class))
                  .filter(Objects::nonNull)
                  .map(DisplayName::value))
          .as("%s dans %s", proof.getKey(), proof.getValue())
          .anyMatch(name -> name.contains(proof.getKey()));
    }
  }

  @Test
  @DisplayName("SC-IMPORT-019 tout export versionné et tout cas de l'oracle est dans le corpus")
  void everyExportIsInTheCorpus() throws IOException, URISyntaxException {
    URL exports = Objects.requireNonNull(getClass().getResource("/php-oracle/exports"));
    try (Stream<Path> files = Files.list(Path.of(exports.toURI()))) {
      assertThat(labels())
          .containsAll(files.map(p -> p.getFileName().toString().replace(".json", "")).toList());
    }
    URL oracle = Objects.requireNonNull(getClass().getResource("/php-oracle/t0-import.json"));
    JsonNode results =
        ImportCompatStack.JSON.readTree(Files.readString(Path.of(oracle.toURI()))).get("results");
    assertThat(results.size()).isPositive();
    results.forEach(r -> assertThat(labels()).contains(r.get("name").asString()));
  }

  @Test
  @DisplayName("SC-IMPORT-019 libellés distincts, aucun cas ni comparé ni rattaché")
  void everyCaseIsComparedOrAttached() {
    assertThat(labels()).hasSameSizeAs(CORPUS);
    assertThat(CORPUS)
        .allSatisfy(c -> {
          if (c.compared()) {
            assertThat(c.symfony()).as(c.label()).isEqualTo(c.service());
          } else {
            assertThat(T1MirrorSeed.INTENTIONAL_DIVERGENCES).contains(c.divergence());
          }
        });
    assertThat(labels()).contains("reference", "edge", "numbering-248", "large-5000");
  }

  @Test
  @DisplayName("SC-IMPORT-019 le grand export porte 5 000 cartes et reste sous 20 Mio")
  void largeExport() {
    byte[] large = T1MirrorSeed.large();
    assertThat(large.length).isLessThan(20 * 1024 * 1024);
    assertThat(ImportCompatStack.JSON.readTree(large).get("cards").size())
        .isEqualTo(T1MirrorSeed.LARGE_CARDS);
  }
}
