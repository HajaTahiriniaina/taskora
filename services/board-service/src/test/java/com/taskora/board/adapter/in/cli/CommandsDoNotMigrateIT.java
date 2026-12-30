package com.taskora.board.adapter.in.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.BoardServiceApplication;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.TokenVectors;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * U14-T3 (phase-3-board-workorder-t0-t1.md §14.3, écart N3 de la répétition du 01/12) — {@code
 * --board.verify} et {@code --board.outbox-drain} valident le schéma {@code board} sans jamais le
 * migrer : avec une migration en attente ({@code V999__pending_probe.sql}, ajoutée par {@code
 * --spring.flyway.locations}), code de sortie 1 et {@code board.flyway_schema_history} inchangée.
 *
 * <p>Les commandes sont lancées comme le fait {@link BoardServiceApplication#main} (sans serveur
 * web, relais planifié coupé) ; une exception au démarrage vaut code 1, comme une exception non
 * rattrapée de {@code main}. Après chaque test, une sonde appliquée par erreur est retirée sous
 * root pour ne pas casser les autres tests d'intégration (même conteneur MariaDB).
 */
class CommandsDoNotMigrateIT {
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
    // Schéma board au niveau courant (V1, V2), comme après un démarrage HTTP normal.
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

  /** Lance la commande comme {@code main}, rend son code de sortie. */
  private static int command(String... options) {
    List<String> args = new ArrayList<>();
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
    args.addAll(List.of(options));
    args.add("--board.outbox.relay.enabled=false");
    SpringApplication app = new SpringApplication(BoardServiceApplication.class);
    app.setWebApplicationType(WebApplicationType.NONE);
    try {
      ConfigurableApplicationContext context = app.run(args.toArray(String[]::new));
      return SpringApplication.exit(context);
    } catch (RuntimeException e) {
      return 1;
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

  private Path baseline() {
    Path file = dir.resolve("baseline.json");
    assertThat(command("--board.verify=baseline", "--board.verify.baseline-file=" + file))
        .as("baseline sans sonde")
        .isZero();
    return file;
  }

  @Test
  @DisplayName(
      "U14-T3 / N3 — verify=check avec une migration en attente → code 1, flyway_schema_history inchangée, sonde absente")
  void verifyDoesNotMigrate() {
    Path file = baseline();
    Map<String, Object> before = history();
    int code =
        command(PROBE_LOCATIONS, "--board.verify=check", "--board.verify.baseline-file=" + file);
    assertThat(history())
        .as("flyway_schema_history (lignes, MAX(installed_rank))")
        .isEqualTo(before);
    assertThat(probeTableExists()).as("table de la sonde").isFalse();
    assertThat(code).as("code de sortie").isEqualTo(1);
  }

  @Test
  @DisplayName(
      "U14-T3 / N3 — outbox-drain avec une migration en attente → code 1, flyway_schema_history inchangée, sonde absente")
  void outboxDrainDoesNotMigrate() {
    Map<String, Object> before = history();
    int code = command(PROBE_LOCATIONS, "--board.outbox-drain");
    assertThat(history())
        .as("flyway_schema_history (lignes, MAX(installed_rank))")
        .isEqualTo(before);
    assertThat(probeTableExists()).as("table de la sonde").isFalse();
    assertThat(code).as("code de sortie").isEqualTo(1);
  }

  @Test
  @DisplayName("U14-T3 / N3 — sans sonde, verify=baseline → 0 et flyway_schema_history inchangée")
  void verifyWithoutProbe() {
    Map<String, Object> before = history();
    baseline();
    assertThat(history()).isEqualTo(before);
    assertThat(probeTableExists()).isFalse();
  }
}
