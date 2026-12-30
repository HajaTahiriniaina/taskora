package com.taskora.board.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.BoardServiceApplication;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.TokenVectors;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * m2 (rattaché à N3 / U14-T3) — une option apparentée à une commande mais non reconnue (préfixe
 * seul, faute de frappe) est refusée avant tout contexte Spring : code 1, rien migré, aucune
 * commande exécutée. Montage repris de {@code CommandsDoNotMigrateIT}.
 */
class CommandPrefixRefusedIT {
  private static final String PROBE_LOCATIONS =
      "--spring.flyway.locations=classpath:db/migration,classpath:db/pending-probe";

  @TempDir Path dir;

  private static String secret(String prefix) {
    byte[] b = new byte[16];
    new SecureRandom().nextBytes(b);
    return prefix + HexFormat.of().formatHex(b);
  }

  private static final String IDENTITY_TO_BOARD = secret("test-identity-to-board-");
  private static final String BOARD_TO_NOTIFICATION = secret("test-board-to-notification-");
  private static final String BOARD_TO_ATTACHMENT = secret("test-board-to-attachment-");

  @BeforeAll
  static void schemaAtCurrentVersion() {
    Flyway.configure()
        .dataSource(
            BoardDatabase.jdbcUrl("taskora"),
            BoardDatabase.BOARD_USER,
            BoardDatabase.BOARD_PASSWORD)
        .schemas("board")
        .defaultSchema("board")
        .createSchemas(false)
        .locations("classpath:db/migration")
        .load()
        .migrate();
  }

  @AfterAll
  static void closeRootPool() {
    BoardDatabase.closeRootPool();
  }

  @BeforeEach
  void emptyWorld() {
    BoardDatabase.reset();
  }

  @AfterEach
  void removeProbeIfApplied() {
    BoardDatabase.rootExecute(
        List.of(
            "DELETE FROM board.flyway_schema_history WHERE version = '999'",
            "DROP TABLE IF EXISTS board.pending_probe"));
  }

  /** Résultat de {@code launch} et ce qu'il a écrit sur stderr. */
  private record Launched(OptionalInt code, String stderr) {}

  /** Lance avec la sonde de migration en attente (V999) : prouve qu'aucune migration n'a lieu. */
  private static Launched launch(String... options) {
    return launch(true, options);
  }

  /** Lance sans la sonde : la base reste au schéma courant, la commande exacte peut aboutir. */
  private static Launched launchWithoutProbe(String... options) {
    return launch(false, options);
  }

  private static Launched launch(boolean withProbe, String... options) {
    List<String> args = new ArrayList<>();
    args.add("--server.port=0");
    args.add("--spring.datasource.url=" + BoardDatabase.jdbcUrl("taskora"));
    args.add("--spring.datasource.username=" + BoardDatabase.BOARD_USER);
    args.add("--spring.datasource.password=" + BoardDatabase.BOARD_PASSWORD);
    args.add("--board.jwt.public-key-path=" + TokenVectors.shared().publicPem());
    args.add("--board.internal.identity-to-board-secret=" + IDENTITY_TO_BOARD);
    args.add("--NOTIFICATION_INTERNAL_URL=http://127.0.0.1:9");
    args.add("--INTERNAL_SECRET_BOARD_TO_NOTIFICATION=" + BOARD_TO_NOTIFICATION);
    args.add("--STORAGE_INTERNAL_URL=http://127.0.0.1:9");
    args.add("--INTERNAL_SECRET_BOARD_TO_ATTACHMENT=" + BOARD_TO_ATTACHMENT);
    args.add("--board.legacy.schema=taskora");
    args.add("--board.legacy.zone=Europe/Paris");
    args.add("--board.routing.marker=false");
    args.add("--board.purge.enabled=false");
    if (withProbe) {
      args.add(PROBE_LOCATIONS);
    }
    args.addAll(List.of(options));
    PrintStream originalErr = System.err;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
    try {
      OptionalInt code = BoardServiceApplication.launch(args.toArray(String[]::new));
      return new Launched(code, captured.toString(StandardCharsets.UTF_8));
    } finally {
      System.setErr(originalErr);
    }
  }

  private static Map<String, Object> history() {
    return BoardDatabase.query(
            "SELECT COUNT(*) AS n, MAX(installed_rank) AS maxRank FROM board.flyway_schema_history")
        .getFirst();
  }

  private static boolean probeTableExists() {
    return BoardDatabase.count(
            "SELECT COUNT(*) FROM information_schema.TABLES"
                + " WHERE TABLE_SCHEMA = 'board' AND TABLE_NAME = 'pending_probe'")
        > 0;
  }

  @Test
  @DisplayName(
      "m2 — --board.verify.baseline-file seul → code 1, schéma inchangé, aucun fichier, stderr sans valeur")
  void prefixOnlyIsRefused() {
    Path file = dir.resolve("baseline.json");
    Map<String, Object> before = history();

    Launched result = launch("--board.verify.baseline-file=" + file);

    assertThat(result.code()).as("code de sortie").isEqualTo(OptionalInt.of(1));
    assertThat(history()).as("flyway_schema_history").isEqualTo(before);
    assertThat(probeTableExists()).as("table de la sonde").isFalse();
    assertThat(file).as("fichier de baseline").doesNotExist();
    assertThat(result.stderr())
        .contains("board.command.refused=board.verify.baseline-file")
        .doesNotContain(file.toString());
  }

  @Test
  @DisplayName("m2 — --board.verifyy=check → code 1, schéma inchangé, aucune commande exécutée")
  void typoIsRefused() {
    Path file = dir.resolve("baseline.json");
    Map<String, Object> before = history();

    Launched result = launch("--board.verifyy=check", "--board.verify.baseline-file=" + file);

    assertThat(result.code()).as("code de sortie").isEqualTo(OptionalInt.of(1));
    assertThat(history()).as("flyway_schema_history").isEqualTo(before);
    assertThat(probeTableExists()).as("table de la sonde").isFalse();
    assertThat(file).as("fichier de baseline").doesNotExist();
    assertThat(result.stderr()).contains("board.command.refused=board.verifyy");
  }

  @Test
  @DisplayName(
      "m2 — non-régression : verify=baseline + baseline-file via launch, sans sonde → 0, fichier créé")
  void exactCommandStillWorks() {
    Path file = dir.resolve("baseline.json");
    Map<String, Object> before = history();

    Launched result =
        launchWithoutProbe("--board.verify=baseline", "--board.verify.baseline-file=" + file);

    assertThat(result.code()).as("code de sortie").isEqualTo(OptionalInt.of(0));
    assertThat(file).as("fichier de baseline").exists().isNotEmptyFile();
    assertThat(history()).as("flyway_schema_history").isEqualTo(before);
    assertThat(probeTableExists()).as("table de la sonde").isFalse();
  }
}
