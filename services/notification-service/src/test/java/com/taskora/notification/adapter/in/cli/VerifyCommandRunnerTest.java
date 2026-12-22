package com.taskora.notification.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.application.port.in.VerifyNotificationInvariantsUseCase;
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
 * SC-NOTIF-030 (N-ADR-11 point 4, modèle A-ATT-15) — {@link VerifyCommandRunner} dans la JVM de
 * test, port entrant simulé : analyse de la ligne de commande, fichier d'état, codes 0, 1 et 2,
 * sortie de nombres seulement. Rouge tant que {@link VerifyCommandRunner} n'est pas écrit.
 */
class VerifyCommandRunnerTest {
  private static final String TYPE = "V-N1.type_inconnu";
  private static final String NO_BOARD = "V-N2.carte_sans_tableau";
  private static final String OTHER_BOARD = "V-N2.carte_autre_tableau";
  private static final String HASH = "V-N3.hachage_faux";
  private static final String OUT_OF_LIST = "V-N4.endpoint_hors_liste";
  private static final String KEYS = "V-N4.cles_hors_motif";
  private static final String DUPLICATES = "V-N5.doublons_5s";
  private static final List<String> ALL =
      List.of(TYPE, NO_BOARD, OTHER_BOARD, HASH, OUT_OF_LIST, KEYS, DUPLICATES);

  @TempDir Path tmp;

  private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

  private int run(boolean baseline, Path file, VerifyNotificationInvariantsUseCase invariants) {
    PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
    return new VerifyCommandRunner(invariants, out)
        .run(new VerifyCommandRunner.Request(baseline, file));
  }

  private String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  /** Les sept compteurs ; {@code values} dans l'ordre de {@link #ALL}. */
  private static VerifyNotificationInvariantsUseCase counters(long... values) {
    Map<String, Long> map = new LinkedHashMap<>();
    for (int i = 0; i < ALL.size(); i++) {
      map.put(ALL.get(i), i < values.length ? values[i] : 0L);
    }
    return () -> map;
  }

  private Path state(String json) throws IOException {
    return Files.writeString(tmp.resolve("etat.json"), json);
  }

  @Test
  @DisplayName("SC-NOTIF-030 option détectée seulement avec « --notification.verify= »")
  void requested() {
    assertThat(VerifyCommandRunner.requested("--a", "--notification.verify=check")).isTrue();
    assertThat(VerifyCommandRunner.requested("--notification.verify=")).isTrue();
    assertThat(VerifyCommandRunner.requested("--notification.verify.baseline-file=x")).isFalse();
    assertThat(VerifyCommandRunner.requested("--notification.push-drain")).isFalse();
    assertThat(VerifyCommandRunner.requested()).isFalse();
  }

  @Test
  @DisplayName("SC-NOTIF-030 analyse : modes baseline et check avec leur fichier d'état")
  void parseValid() {
    assertThat(
            VerifyCommandRunner.parse(
                "--autre=1",
                "--notification.verify=baseline",
                "--notification.verify.baseline-file=/x/etat.json"))
        .isEqualTo(new VerifyCommandRunner.Request(true, Path.of("/x/etat.json")));
    assertThat(
            VerifyCommandRunner.parse(
                "--notification.verify.baseline-file=etat.json", "--notification.verify=check"))
        .isEqualTo(new VerifyCommandRunner.Request(false, Path.of("etat.json")));
  }

  static Stream<List<String>> invalidCommandLines() {
    String file = "--notification.verify.baseline-file=/x/etat.json";
    return Stream.of(
        List.of(),
        List.of("--notification.verify=autre", file),
        List.of("--notification.verify=", file),
        List.of(file),
        List.of("--notification.verify=check"),
        List.of("--notification.verify=check", "--notification.verify.baseline-file="));
  }

  @ParameterizedTest(name = "[{index}]")
  @MethodSource("invalidCommandLines")
  @DisplayName("SC-NOTIF-030 analyse : mode inconnu ou fichier d'état absent → demande refusée")
  void parseInvalid(List<String> args) {
    assertThat(VerifyCommandRunner.parse(args.toArray(String[]::new))).isNull();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 baseline : code 0 même avec des écarts, état version 1 de nombres seulement,"
          + " aucun fichier temporaire restant ; puis check inchangé : code 0")
  void baselineWritesThenCheckReads() throws IOException {
    Path file = tmp.resolve("etat.json");
    assertThat(run(true, file, counters(3, 0, 0, 1, 0, 0, 2))).isZero();
    assertThat(Files.readString(file))
        .isEqualTo(
            "{\"version\":1,\"counters\":{\""
                + TYPE
                + "\":3,\""
                + NO_BOARD
                + "\":0,\""
                + OTHER_BOARD
                + "\":0,\""
                + HASH
                + "\":1,\""
                + OUT_OF_LIST
                + "\":0,\""
                + KEYS
                + "\":0,\""
                + DUPLICATES
                + "\":2}}");
    try (Stream<Path> files = Files.list(tmp)) {
      assertThat(files).containsExactly(file);
    }
    assertThat(run(false, file, counters(3, 0, 0, 1, 0, 0, 2))).isZero();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 la sortie ne contient que des lignes « V-Nn.nom=nombre » : aucune adresse,"
          + " aucun endpoint, aucun message")
  void outputIsNumbersOnly() throws IOException {
    Path file = tmp.resolve("etat.json");
    run(true, file, counters(1, 2, 3, 4, 5, 6, 7));
    run(false, file, counters(1, 2, 3, 4, 5, 6, 7));
    List<String> lines = output().lines().filter(l -> !l.isBlank()).toList();
    assertThat(lines).isNotEmpty();
    assertThat(lines).allMatch(l -> l.matches("V-N[0-9]+\\.[a-z_0-9]+=[0-9]+"));
    assertThat(lines).contains(TYPE + "=1", NO_BOARD + "=2", DUPLICATES + "=7");
  }

  @Test
  @DisplayName("SC-NOTIF-030 baseline : l'état précédent est remplacé")
  void baselineReplaces() throws IOException {
    Path file = state("ancien contenu");
    assertThat(run(true, file, counters(1))).isZero();
    assertThat(Files.readString(file)).contains("\"" + TYPE + "\":1").doesNotContain("ancien");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {TYPE, NO_BOARD, OTHER_BOARD, HASH, OUT_OF_LIST, KEYS, DUPLICATES})
  @DisplayName(
      "SC-NOTIF-030 check : hausse de chacun des 5 écarts (V-N1 à V-N5, 7 compteurs) → code 2 ;"
          + " sans hausse → 0 ; baisse → 0")
  void increaseOfEachCounterIsExit2(String counter) throws IOException {
    Path file = tmp.resolve("etat.json");
    assertThat(run(true, file, counters())).isZero();
    long[] more = new long[ALL.size()];
    more[ALL.indexOf(counter)] = 1;
    assertThat(run(false, file, counters(more))).as(counter).isEqualTo(2);
    assertThat(run(false, file, counters())).as("sans hausse").isZero();
    long[] inherited = new long[ALL.size()];
    inherited[ALL.indexOf(counter)] = 3;
    assertThat(run(true, file, counters(inherited))).isZero();
    assertThat(run(false, file, counters(inherited))).as("écart hérité inchangé").isZero();
    inherited[ALL.indexOf(counter)] = 2;
    assertThat(run(false, file, counters(inherited))).as("baisse").isZero();
    inherited[ALL.indexOf(counter)] = 4;
    assertThat(run(false, file, counters(inherited))).as("hausse de 3 à 4").isEqualTo(2);
  }

  @Test
  @DisplayName("SC-NOTIF-030 check : un compteur absent de l'état est compté depuis 0")
  void absentCounterCountsFromZero() throws IOException {
    Path empty = state("{\"version\":1,\"counters\":{}}");
    assertThat(run(false, empty, counters())).isZero();
    assertThat(run(false, empty, counters(0, 0, 0, 0, 0, 0, 1))).isEqualTo(2);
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
  @DisplayName("SC-NOTIF-030 check : état illisible → 1, les compteurs ne sont pas lus")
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
  }

  @Test
  @DisplayName("SC-NOTIF-030 check sans fichier d'état : 1, sans chemin dans la sortie")
  void missingState() {
    assertThat(run(false, tmp.resolve("absent.json"), counters())).isEqualTo(1);
    assertThat(output()).doesNotContain(tmp.toString());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 baseline dans un dossier absent : 1, rien n'est créé, aucun chemin affiché")
  void unwritableState() {
    Path file = tmp.resolve("absent").resolve("etat.json");
    assertThat(run(true, file, counters())).isEqualTo(1);
    assertThat(file.getParent()).doesNotExist();
    assertThat(output()).doesNotContain(tmp.toString());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-030 échec de la lecture des compteurs (base injoignable) : 1, aucun état écrit, ni"
          + " adresse ni message de l'erreur dans la sortie")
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
    assertThat(output()).doesNotContain("secret-host").doesNotContain("jdbc:");
  }
}
