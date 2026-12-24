package com.taskora.imports.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.CommandJvm;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.FakeBoard;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.Jwt;
import com.taskora.imports.support.Sentinels;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * SC-IMPORT-051 — base sans le schéma {@code import} à jour : les commandes refusent et ne migrent
 * rien. MariaDB propre à la classe : celle des autres tests est déjà migrée.
 */
class CommandSchemaIT {
  private static final String ROOT_PASSWORD = "t" + Sentinels.hex(16);
  private static MariaDBContainer db;

  @TempDir Path tmp;

  @BeforeAll
  @SuppressWarnings("resource")
  static void start() throws SQLException {
    db =
        new MariaDBContainer(
                DockerImageName.parse(ImportDatabase.IMAGE).asCompatibleSubstituteFor("mariadb"))
            .withDatabaseName("taskora")
            .withUsername("root")
            .withPassword(ROOT_PASSWORD)
            .withEnv("MARIADB_ROOT_PASSWORD", ROOT_PASSWORD)
            .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci")
            .withCopyFileToContainer(
                MountableFile.forClasspathResource("schema/taskora-schema.sql"),
                "/docker-entrypoint-initdb.d/05-taskora-schema.sql");
    db.start();
    List<String> setup = new ArrayList<>();
    setup.add("CREATE DATABASE `import` CHARACTER SET utf8mb4");
    setup.add("CREATE USER 'import'@'%' IDENTIFIED BY '" + ImportDatabase.IMPORT_PASSWORD + "'");
    setup.addAll(ImportDatabase.grantStatements());
    setup.add(
        "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
            + " VALUES (1, 'alice@schema-it.exemple.test', 'Alice', 'h', '#6366f1', '[]',"
            + " '2026-12-01 10:00:00')");
    try (Connection c = root();
        Statement s = c.createStatement()) {
      for (String sql : setup) {
        s.execute(sql);
      }
    }
  }

  @AfterAll
  static void stop() {
    if (db != null) {
      db.stop();
    }
  }

  private static Connection root() throws SQLException {
    return DriverManager.getConnection(db.getJdbcUrl(), "root", ROOT_PASSWORD);
  }

  private static long importTables() throws SQLException {
    try (Connection c = root();
        Statement s = c.createStatement();
        ResultSet rs =
            s.executeQuery(
                "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'import'")) {
      rs.next();
      return rs.getLong(1);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"trello", "baseline"})
  @DisplayName("SC-IMPORT-051 — schéma pas à jour : code 1, aucun serveur, aucune migration Flyway")
  void refusedWithoutMigrating(String command) throws IOException, SQLException {
    try (FakeBoard board = new FakeBoard()) {
      Map<String, String> env = Sentinels.baseEnv();
      env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
      env.put("IMPORT_DB_URL", db.getJdbcUrl());
      env.put("BOARD_INTERNAL_URL", board.url());
      Path file = Files.write(tmp.resolve("export.json"), Exports.bytes(Exports.oneCard()));
      String[] args =
          "trello".equals(command)
              ? new String[] {
                "--import.trello=" + file, "--import.owner=alice@schema-it.exemple.test"
              }
              : new String[] {
                "--import.verify=baseline",
                "--import.verify.baseline-file=" + tmp.resolve("etat.json")
              };

      CommandJvm.Result r = CommandJvm.run(env, args);

      assertThat(r.servedHttp()).isFalse();
      assertThat(r.exitCode()).as(r.output()).isEqualTo(1);
      assertThat(r.output()).doesNotContain("Migrating schema");
      Sentinels.secrets().forEach(s -> assertThat(r.output()).doesNotContain(s));
      assertThat(importTables()).as("ni file_claim ni historique Flyway").isZero();
      assertThat(board.connections()).isZero();
    }
  }
}
