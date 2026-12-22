package com.taskora.imports.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.taskora.imports.support.ImportDatabase;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-IMPORT-033 (critique) — compte MariaDB {@code import} créé avec {@code db/import-grants.sql}
 * (source unique, I-ADR-2) : droits <b>exactement</b> ceux d'I-ADR-2 (égalité stricte des listes),
 * requêtes du service autorisées, toutes les autres refusées (1142 table, 1143 colonne).
 */
class ImportDbPrivilegesIT {
  private static final String GRANTEE = "'import'@'%'";

  @BeforeAll
  static void fixture() {
    ImportDatabase.container();
    ImportDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.`user` WHERE email LIKE '%@import-it.exemple.test'",
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
                + " VALUES (9201, 'alice@import-it.exemple.test', 'Alice', 'hash-factice',"
                + " '#6366f1', '[]', '2026-12-01 10:00:00'), (9202, 'bob@import-it.exemple.test',"
                + " 'Bob', 'hash-factice', '#6366f1', '[]', '2026-12-01 10:00:00')",
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id)"
                + " VALUES (9201, 'Tableau', 'ocean', '2026-12-01 10:00:00', 9201)",
            "INSERT INTO taskora.board_member (id, role, favorite, joined_at, board_id, user_id)"
                + " VALUES (9201, 'owner', 0, '2026-12-01 10:00:00', 9201, 9201), (9202, 'member',"
                + " 0, '2026-12-01 10:00:00', 9201, 9202)",
            "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (9201, 'Liste',"
                + " 1, 9201)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at,"
                + " list_id, number, board_id) VALUES (9201, 'Carte', 1, 0, 'none',"
                + " '2026-12-01 10:00:00', 9201, 1, 9201)",
            "INSERT INTO taskora.trello_import_file (id, trello_id, url, name, bytes, date, cover,"
                + " status, board_id, card_id) VALUES (9201, 'aaaaaaaaaaaaaaaaaaaaaaaa',"
                + " 'https://trello.com/1/cards/x', 'f.pdf', 10, '2026-12-01 10:00:00', 0,"
                + " 'pending', 9201, 9201)"));
  }

  private static Set<String> strings(String sql, Object... args) {
    return ImportDatabase.query(sql, args).stream()
        .map(r -> r.values().stream().map(String::valueOf).collect(Collectors.joining(" ")))
        .collect(Collectors.toCollection(TreeSet::new));
  }

  @Test
  @DisplayName("SC-IMPORT-033 USER_PRIVILEGES : USAGE seul")
  void userPrivileges() {
    assertThat(
            strings(
                "SELECT PRIVILEGE_TYPE FROM information_schema.USER_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactly("USAGE");
  }

  @Test
  @DisplayName("SC-IMPORT-033 SCHEMA_PRIVILEGES : 8 droits sur import, aucun ailleurs")
  void schemaPrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, PRIVILEGE_TYPE FROM information_schema.SCHEMA_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "import SELECT",
            "import INSERT",
            "import UPDATE",
            "import DELETE",
            "import CREATE",
            "import ALTER",
            "import INDEX",
            "import REFERENCES");
  }

  @Test
  @DisplayName(
      "SC-IMPORT-033 TABLE_PRIVILEGES : SELECT et DELETE sur trello_import_file, rien d'autre")
  void tablePrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, TABLE_NAME, PRIVILEGE_TYPE FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "taskora trello_import_file SELECT", "taskora trello_import_file DELETE");
  }

  @Test
  @DisplayName("SC-IMPORT-033 COLUMN_PRIVILEGES : exactement les 11 lignes d'I-ADR-2")
  void columnPrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME, PRIVILEGE_TYPE FROM information_schema.COLUMN_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "taskora trello_import_file status UPDATE",
            "taskora trello_import_file error UPDATE",
            "taskora trello_import_file attachment_id UPDATE",
            "taskora board id SELECT",
            "taskora board deleted_at SELECT",
            "taskora board_member board_id SELECT",
            "taskora board_member user_id SELECT",
            "taskora board_member role SELECT",
            "taskora user id SELECT",
            "taskora user name SELECT",
            "taskora user email SELECT");
  }

  private static void run(String sql) throws SQLException {
    try (Connection c = ImportDatabase.importConnection();
        Statement s = c.createStatement()) {
      s.execute(sql);
    }
  }

  private static SQLException refusal(String sql) {
    return catchThrowableOfType(SQLException.class, () -> run(sql));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "SELECT id, trello_id, url, name, bytes, date, cover, status, error, board_id, card_id, uploader_id, attachment_id FROM taskora.trello_import_file",
        "SELECT * FROM taskora.trello_import_file",
        "UPDATE taskora.trello_import_file SET status = 'failed', error = 'Refusé par Trello (HTTP 500)' WHERE id = 9201",
        "UPDATE taskora.trello_import_file SET status = 'pending', error = NULL WHERE id = 9201",
        "UPDATE taskora.trello_import_file SET status = 'done', attachment_id = NULL WHERE id = 9201",
        "DELETE FROM taskora.trello_import_file WHERE id = 99999",
        "SELECT id, deleted_at FROM taskora.board",
        "SELECT board_id, user_id, role FROM taskora.board_member",
        "SELECT id, name, email FROM taskora.user",
        "SELECT DISTINCT u.id, u.name FROM user u JOIN board_member m ON m.user_id = u.id WHERE m.board_id IN (SELECT board_id FROM board_member WHERE user_id = 9201) ORDER BY u.id"
      })
  @DisplayName("SC-IMPORT-033 requête du service : autorisée")
  void allowed(String sql) throws SQLException {
    run(sql);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover, status, board_id, card_id) VALUES ('bbbbbbbbbbbbbbbbbbbbbbbb', 'u', 'n', 1, '2026-12-01 10:00:00', 0, 'pending', 9201, 9201)",
        "UPDATE taskora.trello_import_file SET url = 'https://autre.exemple.test' WHERE id = 9201",
        "UPDATE taskora.trello_import_file SET bytes = 1 WHERE id = 9201",
        "UPDATE taskora.trello_import_file SET board_id = 1 WHERE id = 9201",
        "SELECT title FROM taskora.board",
        "SELECT * FROM taskora.board",
        "UPDATE taskora.board SET title = 'x'",
        "DELETE FROM taskora.board",
        "SELECT password FROM taskora.user",
        "SELECT * FROM taskora.user",
        "SELECT joined_at FROM taskora.board_member",
        "INSERT INTO taskora.board_member (role, favorite, joined_at, board_id, user_id) VALUES ('member', 0, '2026-12-01 10:00:00', 9201, 9202)",
        "DELETE FROM taskora.board_member",
        "SELECT * FROM taskora.card",
        "SELECT id FROM taskora.card",
        "INSERT INTO taskora.card (title, position, completed, priority, created_at, list_id, number, board_id) VALUES ('x', 1, 0, 'none', '2026-12-01 10:00:00', 9201, 7, 9201)",
        "UPDATE taskora.card SET description = 'x'",
        "DELETE FROM taskora.card",
        "SELECT * FROM taskora.comment",
        "UPDATE taskora.comment SET content = 'x'",
        "SELECT * FROM taskora.attachment",
        "SELECT * FROM taskora.board_list",
        "SELECT * FROM taskora.label",
        "SELECT * FROM taskora.checklist_item",
        "SELECT * FROM taskora.activity",
        "SELECT * FROM taskora.notification",
        "SELECT * FROM taskora.push_subscription",
        "SELECT * FROM taskora.internal_event_receipt",
        "CREATE TABLE taskora.import_probe (a INT)",
        "ALTER TABLE taskora.trello_import_file ADD COLUMN probe INT",
        "DROP TABLE taskora.trello_import_file",
        "CREATE INDEX import_probe ON taskora.board_member (role)",
        "SELECT * FROM mysql.user"
      })
  @DisplayName("SC-IMPORT-033 requête hors liste : refusée (1142 ou 1143)")
  void denied(String sql) {
    SQLException e = refusal(sql);
    assertThat((Object) e).as(sql).isNotNull();
    assertThat(e.getErrorCode()).as(sql + " : " + e.getMessage()).isIn(1142, 1143);
  }

  @Test
  @DisplayName("SC-IMPORT-033 schéma import : DML et DDL permis (comme notification), DROP refusé")
  void importSchema() throws SQLException {
    run(
        "CREATE TABLE `import`.probe_t0 (file_id INT PRIMARY KEY, claimed_until DATETIME(3) NOT NULL, owner CHAR(36) NOT NULL)");
    run(
        "INSERT INTO `import`.probe_t0 VALUES (1, '2026-12-17 10:00:00.000', 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa')");
    run(
        "UPDATE `import`.probe_t0 SET owner = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb' WHERE file_id = 1");
    run("ALTER TABLE `import`.probe_t0 ADD COLUMN extra INT NULL");
    run("CREATE INDEX probe_idx ON `import`.probe_t0 (claimed_until)");
    run("SELECT * FROM `import`.probe_t0");
    run("DELETE FROM `import`.probe_t0");
    SQLException drop = refusal("DROP TABLE `import`.probe_t0");
    assertThat((Object) drop).isNotNull();
    assertThat(drop.getErrorCode()).isEqualTo(1142);
    ImportDatabase.rootExecute(List.of("DROP TABLE IF EXISTS `import`.probe_t0"));
  }

  @Test
  @DisplayName("SC-IMPORT-033 création d'une base : refusée (1044)")
  void createDatabaseDenied() {
    SQLException e = refusal("CREATE DATABASE import_probe");
    assertThat((Object) e).isNotNull();
    assertThat(e.getErrorCode()).isEqualTo(1044);
  }

  @Test
  @DisplayName("SC-IMPORT-033 aucun droit global ni GRANT OPTION")
  void noGrantOption() {
    assertThat(
            strings(
                "SELECT IS_GRANTABLE FROM information_schema.USER_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactly("NO");
    assertThat(
            strings(
                "SELECT IS_GRANTABLE FROM information_schema.SCHEMA_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactly("NO");
  }

  @Test
  @DisplayName("SC-IMPORT-033 le fichier de droits ne contient que les 6 instructions d'I-ADR-2")
  void grantsFileIsClosed() {
    assertThat(ImportDatabase.grantStatements())
        .hasSize(6)
        .allSatisfy(s -> assertThat(s).startsWith("GRANT ").endsWith("TO `import`@`%`"));
  }
}
