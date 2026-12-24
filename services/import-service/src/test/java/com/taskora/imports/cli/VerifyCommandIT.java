package com.taskora.imports.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.CommandJvm;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-025 (partie T1) — {@code --import.verify=baseline|check} : V-I1, V-I3, V-I4, V-I7. */
class VerifyCommandIT extends ImportWebTestBase {
  private static final String BASELINE = "--import.verify=baseline";
  private static final String CHECK_MODE = "--import.verify=check";
  private static final String FILE_ARG = "--import.verify.baseline-file=";
  private static final String GOOD_URL =
      "https://trello.com/1/cards/5f0b9c1a2d3e4f5061728394/attachments/5f0b9c1a2d3e4f5061728395/download/f.pdf";
  private static final String NAME = "nom-sentinelle.pdf";

  @TempDir Path tmp;

  @BeforeEach
  void files() {
    clean();
    ImportDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id) VALUES"
                + " (7002, 'Fichiers', 'ocean', '2026-12-01 10:00:00', 7001)",
            "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (7002, 'L', 0, 7002)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
                + " number, board_id) VALUES (7002, 'C', 0, 0, 'none', '2026-12-01 10:00:00', 7002, 1,"
                + " 7002)",
            // Écart hérité toléré (V-I1) : « done » sans pièce jointe.
            row("herite", "done", GOOD_URL),
            row("sain", "pending", GOOD_URL),
            claim(1, "2099-01-01 00:00:00")));
  }

  @AfterEach
  void clean() {
    ImportDatabase.rootExecute(
        List.of("DELETE FROM taskora.board WHERE id = 7002", "DELETE FROM `import`.file_claim"));
  }

  private static String row(String trelloId, String status, String url) {
    return "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover, status,"
        + " board_id, card_id) VALUES ('"
        + trelloId
        + "', '"
        + url
        + "', '"
        + NAME
        + "', 1, '2026-12-01 10:00:00', 0, '"
        + status
        + "', 7002, 7002)";
  }

  private static String claim(int fileId, String until) {
    return "INSERT INTO `import`.file_claim (file_id, claimed_until, owner) VALUES ("
        + fileId
        + ", '"
        + until
        + "', '00000000-0000-0000-0000-000000000000')";
  }

  private static Map<String, String> env() {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    env.put("IMPORT_DB_URL", ImportDatabase.jdbcUrl("taskora"));
    return env;
  }

  private Path state() {
    return tmp.resolve("baseline.json");
  }

  private CommandJvm.Result run(String mode, Path file) {
    CommandJvm.Result r = CommandJvm.run(env(), mode, FILE_ARG + file);
    assertThat(r.servedHttp()).as("aucun serveur HTTP").isFalse();
    assertThat(r.output())
        .doesNotContain("Migrating schema")
        .doesNotContain(NAME)
        .doesNotContain("trello.com/1/cards")
        .doesNotContain("evil.exemple.test")
        .doesNotContain(ALICE);
    Sentinels.secrets().forEach(s -> assertThat(r.output()).doesNotContain(s));
    return r;
  }

  private static Object data() {
    return List.of(
        ImportDatabase.query("SELECT * FROM taskora.trello_import_file ORDER BY id").toString(),
        ImportDatabase.query("SELECT * FROM `import`.file_claim ORDER BY file_id").toString());
  }

  private static void assertNumbersOnly(JsonNode node) {
    if (node.isContainer()) {
      node.forEach(VerifyCommandIT::assertNumbersOnly);
    } else {
      assertThat(node.isNumber()).as("valeur %s", node).isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-IMPORT-025 — baseline puis check sans changement : codes 0, écart hérité toléré, nombres seulement, aucune écriture")
  void stable() throws IOException {
    Object before = data();
    CommandJvm.Result baseline = run(BASELINE, state());
    assertThat(baseline.exitCode()).as(baseline.output()).isZero();
    assertThat(baseline.output()).contains("V-I1", "V-I3", "V-I4", "V-I7");
    assertNumbersOnly(JSON.readTree(Files.readString(state())));
    CommandJvm.Result check = run(CHECK_MODE, state());
    assertThat(check.exitCode()).as(check.output()).isZero();
    assertThat(data()).isEqualTo(before);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({"V-I1", "V-I3", "V-I4", "V-I7"})
  @DisplayName("SC-IMPORT-025 — un écart de plus après la baseline : code 2")
  void increase(String invariant) {
    CommandJvm.Result baseline = run(BASELINE, state());
    assertThat(baseline.exitCode()).as(baseline.output()).isZero();
    ImportDatabase.rootExecute(
        List.of(
            switch (invariant) {
              case "V-I1" -> row("neuf", "done", GOOD_URL);
              case "V-I3" -> row("neuf", "bizarre", GOOD_URL);
              case "V-I4" -> row("neuf", "pending", "https://evil.exemple.test/f.pdf");
              default -> claim(2, "2020-01-01 00:00:00");
            }));
    CommandJvm.Result check = run(CHECK_MODE, state());
    assertThat(check.exitCode()).as(check.output()).isEqualTo(2);
  }

  @Test
  @DisplayName("SC-IMPORT-025 — erreurs techniques : état absent ou base injoignable → code 1")
  void technicalErrors() {
    assertThat(run(CHECK_MODE, tmp.resolve("absent.json")).exitCode()).isEqualTo(1);
    Map<String, String> env = env();
    env.put("IMPORT_DB_URL", Sentinels.baseEnv().get("IMPORT_DB_URL"));
    CommandJvm.Result r = CommandJvm.run(env, BASELINE, FILE_ARG + state());
    assertThat(r.servedHttp()).isFalse();
    assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
    assertThat(state()).doesNotExist();
  }
}
