package com.taskora.attachment.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.application.port.in.VerifyAttachmentInvariantsUseCase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-ATTACH-028 (A-ATT-15) — {@link VerifyCommandRunner} dans la JVM de test, port entrant simulé :
 * analyse de la ligne de commande, fichier d'état, codes 0, 1 et 2, sortie de nombres seulement.
 */
class VerifyCommandRunnerTest {
  private static final String PENDING = "V-ATT5.outbox_pending_1min";
  private static final String FAILED = "V-ATT5.outbox_failed";
  private static final String GAP = "V-ATT1.storage_key_hors_motif";

  @TempDir Path tmp;

  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

  private int run(boolean baseline, Path file, VerifyAttachmentInvariantsUseCase invariants) {
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    return new VerifyCommandRunner(invariants, out)
        .run(new VerifyCommandRunner.Request(baseline, file));
  }

  private String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  private static VerifyAttachmentInvariantsUseCase counters(long gap, long pending, long failed) {
    Map<String, Long> values = new LinkedHashMap<>();
    values.put(GAP, gap);
    values.put(PENDING, pending);
    values.put(FAILED, failed);
    return () -> values;
  }

  private Path state(String json) throws IOException {
    return Files.writeString(tmp.resolve("etat.json"), json);
  }

  @Test
  @DisplayName("SC-ATTACH-028 — option détectée seulement avec « --attachment.verify= »")
  void requested() {
    assertThat(VerifyCommandRunner.requested("--a", "--attachment.verify=check")).isTrue();
    assertThat(VerifyCommandRunner.requested("--attachment.verify=")).isTrue();
    assertThat(VerifyCommandRunner.requested("--attachment.verify.baseline-file=x")).isFalse();
    assertThat(VerifyCommandRunner.requested("--attachment.storage-check")).isFalse();
    assertThat(VerifyCommandRunner.requested()).isFalse();
  }

  @Test
  @DisplayName("SC-ATTACH-028 — analyse : modes baseline et check avec leur fichier d'état")
  void parseValid() {
    assertThat(
            VerifyCommandRunner.parse(
                "--autre=1",
                "--attachment.verify=baseline",
                "--attachment.verify.baseline-file=/x/etat.json"))
        .isEqualTo(new VerifyCommandRunner.Request(true, Path.of("/x/etat.json")));
    assertThat(
            VerifyCommandRunner.parse(
                "--attachment.verify.baseline-file=etat.json", "--attachment.verify=check"))
        .isEqualTo(new VerifyCommandRunner.Request(false, Path.of("etat.json")));
  }

  static Stream<List<String>> invalidCommandLines() {
    String file = "--attachment.verify.baseline-file=/x/etat.json";
    return Stream.of(
        List.of(),
        List.of("--attachment.verify=autre", file),
        List.of("--attachment.verify=", file),
        List.of(file),
        List.of("--attachment.verify=check"),
        List.of("--attachment.verify=check", "--attachment.verify.baseline-file="));
  }

  @ParameterizedTest(name = "[{index}]")
  @MethodSource("invalidCommandLines")
  @DisplayName("SC-ATTACH-028 — analyse : mode inconnu ou fichier d'état absent → demande refusée")
  void parseInvalid(List<String> args) {
    assertThat(VerifyCommandRunner.parse(args.toArray(String[]::new))).isNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — baseline : code 0 même avec des écarts, état version 1 de nombres, aucun"
          + " fichier temporaire restant, puis check inchangé : code 0")
  void baselineWritesThenCheckReads() throws IOException {
    Path file = tmp.resolve("etat.json");
    assertThat(run(true, file, counters(3, 0, 0))).isZero();
    assertThat(Files.readString(file))
        .isEqualTo(
            "{\"version\":1,\"counters\":{\""
                + GAP
                + "\":3,\""
                + PENDING
                + "\":0,\""
                + FAILED
                + "\":0}}");
    try (Stream<Path> files = Files.list(tmp)) {
      assertThat(files).containsExactly(file);
    }
    assertThat(run(false, file, counters(3, 0, 0))).isZero();
    assertThat(output().lines()).contains(GAP + "=3", PENDING + "=0", "V-ATT3=non mesuré");
  }

  @Test
  @DisplayName("SC-ATTACH-028 — baseline : l'état précédent est remplacé")
  void baselineReplaces() throws IOException {
    Path file = state("ancien contenu");
    assertThat(run(true, file, counters(1, 0, 0))).isZero();
    assertThat(Files.readString(file)).contains("\"" + GAP + "\":1").doesNotContain("ancien");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — check : hausse d'un compteur → 2 ; baisse → 0 ; compteur absent de l'état"
          + " compté depuis 0")
  void increaseAgainstReference() throws IOException {
    Path file = state("{\"version\":1,\"counters\":{\"" + GAP + "\":2}}");
    assertThat(run(false, file, counters(3, 0, 0))).isEqualTo(2);
    assertThat(run(false, file, counters(1, 0, 0))).isZero();
    Path empty = state("{\"version\":1,\"counters\":{}}");
    assertThat(run(false, empty, counters(0, 0, 0))).isZero();
    assertThat(run(false, empty, counters(1, 0, 0))).isEqualTo(2);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — check : outbox PENDING ancienne ou FAILED → 2 même si l'état en comptait"
          + " davantage (invariants absolus)")
  void absoluteInvariants() throws IOException {
    Path file = state("{\"version\":1,\"counters\":{\"" + PENDING + "\":9,\"" + FAILED + "\":9}}");
    assertThat(run(false, file, counters(0, 1, 0))).isEqualTo(2);
    assertThat(run(false, file, counters(0, 0, 1))).isEqualTo(2);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(
      strings = {
        "{ pas du json",
        "",
        "{}",
        "{\"counters\":{}}",
        "{\"version\":2,\"counters\":{}}",
        "{\"version\":1}",
        "{\"version\":1,\"counters\":[1]}",
        "{\"version\":1,\"counters\":{\"x\":\"1\"}}",
        "{\"version\":1,\"counters\":{\"x\":1.5}}"
      })
  @DisplayName("SC-ATTACH-028 — check : état illisible → 1, les compteurs ne sont pas lus")
  void unreadableState(String json) throws IOException {
    AtomicInteger calls = new AtomicInteger();
    int code =
        run(
            false,
            state(json),
            () -> {
              calls.incrementAndGet();
              return Map.of();
            });
    assertThat(code).isEqualTo(1);
    assertThat(calls).hasValue(0);
    assertThat(output()).startsWith("attachment.verify : erreur technique (");
  }

  @Test
  @DisplayName("SC-ATTACH-028 — check sans fichier d'état : 1, sans chemin dans la sortie")
  void missingState() {
    assertThat(run(false, tmp.resolve("absent.json"), counters(0, 0, 0))).isEqualTo(1);
    assertThat(output())
        .contains("erreur technique (NoSuchFileException)")
        .doesNotContain(tmp.toString());
  }

  @Test
  @DisplayName("SC-ATTACH-028 — baseline dans un dossier absent : 1, rien n'est créé")
  void unwritableState() {
    Path file = tmp.resolve("absent").resolve("etat.json");
    assertThat(run(true, file, counters(0, 0, 0))).isEqualTo(1);
    assertThat(file.getParent()).doesNotExist();
    assertThat(output()).contains("erreur technique").doesNotContain(tmp.toString());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-028 — échec de la lecture des compteurs : 1, classe de l'erreur seulement, aucun"
          + " état écrit")
  void queryFailure() {
    Path file = tmp.resolve("etat.json");
    int code =
        run(
            true,
            file,
            () -> {
              throw new IllegalStateException("jdbc:mariadb://secret-host/taskora");
            });
    assertThat(code).isEqualTo(1);
    assertThat(file).doesNotExist();
    assertThat(output())
        .contains("erreur technique (IllegalStateException)")
        .doesNotContain("secret-host");
  }
}
