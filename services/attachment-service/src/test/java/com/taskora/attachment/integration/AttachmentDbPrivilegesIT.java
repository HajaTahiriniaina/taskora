package com.taskora.attachment.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.taskora.attachment.support.AttachmentDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-ATTACH-019 (critique) — compte MariaDB {@code attachment} créé par le vrai {@code
 * 10-taskora-init.sh} : droits <b>exactement</b> ceux du §4.4 d'attachment-migration.md (égalité
 * stricte des listes, source {@code information_schema}) ; refus 1142 et 1143 ; cascades de la
 * couverture et de {@code trello_import_file} sans droit sur ces tables (AF2) ; {@code INSERT} dans
 * {@code activity} à cinq colonnes.
 *
 * <p>Rouge attendu tant que Manuel n'a pas ajouté le bloc {@code attachment} à l'init (étape 4).
 */
class AttachmentDbPrivilegesIT {
  private static final String GRANTEE = "'attachment'@'%'";
  private static final String HEX = "0123456789abcdef0123456789abcdef";

  @BeforeAll
  static void fixture() {
    AttachmentDatabase.container();
    AttachmentDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.`user` WHERE email LIKE '%@attachment-it.exemple.test'",
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
                + " VALUES (9101, 'alice@attachment-it.exemple.test', 'Alice', 'hash-factice',"
                + " '#6366f1', '[]', '2026-12-01 10:00:00')",
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id)"
                + " VALUES (9101, 'Tableau', 'blue', '2026-12-01 10:00:00', 9101)",
            "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (9101, 'Liste', 1,"
                + " 9101)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
                + " number, board_id) VALUES (9101, 'Carte', 1, 0, 'none', '2026-12-01 10:00:00',"
                + " 9101, 1, 9101)"));
  }

  private static Set<String> strings(String sql, Object... args) {
    return AttachmentDatabase.query(sql, args).stream()
        .map(r -> r.values().stream().map(String::valueOf).collect(Collectors.joining(" ")))
        .collect(Collectors.toCollection(TreeSet::new));
  }

  @Test
  @DisplayName("SC-ATTACH-019 — USER_PRIVILEGES : USAGE seul")
  void userPrivileges() {
    assertThat(
            strings(
                "SELECT PRIVILEGE_TYPE FROM information_schema.USER_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactly("USAGE");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — SCHEMA_PRIVILEGES : 8 droits sur attachment, aucun sur taskora ni ailleurs")
  void schemaPrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, PRIVILEGE_TYPE FROM information_schema.SCHEMA_PRIVILEGES"
                    + " WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "attachment SELECT",
            "attachment INSERT",
            "attachment UPDATE",
            "attachment DELETE",
            "attachment CREATE",
            "attachment ALTER",
            "attachment INDEX",
            "attachment REFERENCES");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — TABLE_PRIVILEGES : taskora.attachment SELECT, INSERT, DELETE ; rien"
          + " d'autre")
  void tablePrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, TABLE_NAME, PRIVILEGE_TYPE FROM"
                    + " information_schema.TABLE_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "taskora attachment SELECT", "taskora attachment INSERT", "taskora attachment DELETE");
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — COLUMN_PRIVILEGES : exactement les colonnes du §4.4 (attachment, activity,"
          + " card, board_list, board, board_member, user)")
  void columnPrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME, PRIVILEGE_TYPE FROM"
                    + " information_schema.COLUMN_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "taskora attachment name UPDATE",
            "taskora attachment thumb_key UPDATE",
            "taskora attachment preview_key UPDATE",
            "taskora activity card_id INSERT",
            "taskora activity actor_id INSERT",
            "taskora activity type INSERT",
            "taskora activity data INSERT",
            "taskora activity created_at INSERT",
            "taskora card id SELECT",
            "taskora card board_id SELECT",
            "taskora card list_id SELECT",
            "taskora card deleted_at SELECT",
            "taskora board_list id SELECT",
            "taskora board_list board_id SELECT",
            "taskora board_list deleted_at SELECT",
            "taskora board id SELECT",
            "taskora board deleted_at SELECT",
            "taskora board_member board_id SELECT",
            "taskora board_member user_id SELECT",
            "taskora board_member role SELECT",
            "taskora user id SELECT",
            "taskora user email SELECT",
            "taskora user name SELECT",
            "taskora user avatar_color SELECT");
  }

  @ParameterizedTest(name = "{1} : {0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "ALTER TABLE taskora.attachment ADD COLUMN x INT|1142",
        "CREATE TABLE taskora.x (id INT)|1142",
        "DROP TABLE taskora.attachment|1142",
        "SELECT password FROM taskora.`user`|1143",
        "SELECT roles FROM taskora.`user`|1143",
        "SELECT archived_at FROM taskora.card|1143",
        "UPDATE taskora.card SET title = 'x' WHERE id = 9101|1142",
        "UPDATE taskora.attachment SET storage_key = 'x' WHERE id = 0|1143",
        "UPDATE taskora.attachment SET size = 1 WHERE id = 0|1143",
        "UPDATE taskora.activity SET type = 'x' WHERE id = 0|1142",
        "SELECT id FROM taskora.activity|1142",
        "SELECT id FROM taskora.comment|1142",
        "SELECT id FROM taskora.trello_import_file|1142",
        "SELECT id FROM taskora.notification|1142",
        "DELETE FROM taskora.card WHERE id = 0|1142"
      })
  @DisplayName("SC-ATTACH-019 — opérations interdites refusées (1142 table, 1143 colonne)")
  void refusals(String sql, int code) {
    SQLException e =
        catchThrowableOfType(
            SQLException.class,
            () -> {
              try (Connection c = AttachmentDatabase.attachmentConnection();
                  Statement s = c.createStatement()) {
                s.execute(sql);
              }
            });
    assertThat((Throwable) e).as("refus attendu : %s", sql).isNotNull();
    assertThat(e.getErrorCode()).as(e.getMessage()).isEqualTo(code);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — DELETE d'une couverture : card.cover_attachment_id et"
          + " trello_import_file.attachment_id remis à NULL sans droit sur ces tables (AF2)")
  void deleteCoverCascades() throws SQLException {
    AttachmentDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
                + " card_id) VALUES (9201, 'c.png', '2026/12/"
                + HEX
                + ".png', 'image/png', 1,"
                + " '2026-12-01 10:00:00', 9101)",
            "UPDATE taskora.card SET cover_attachment_id = 9201 WHERE id = 9101",
            "INSERT INTO taskora.trello_import_file (trello_id, url, name, bytes, date, cover,"
                + " status, board_id, card_id, attachment_id) VALUES ('t9201',"
                + " 'https://trello.exemple.test/f', 'c.png', 1, '2026-12-01 10:00:00', 1, 'done',"
                + " 9101, 9101, 9201)"));
    try (Connection c = AttachmentDatabase.attachmentConnection();
        PreparedStatement ps = c.prepareStatement("DELETE FROM taskora.attachment WHERE id = ?")) {
      ps.setLong(1, 9201);
      assertThat(ps.executeUpdate()).isEqualTo(1);
    }
    assertThat(
            AttachmentDatabase.query("SELECT cover_attachment_id FROM taskora.card WHERE id = 9101")
                .getFirst()
                .get("cover_attachment_id"))
        .isNull();
    assertThat(
            AttachmentDatabase.query(
                    "SELECT attachment_id FROM taskora.trello_import_file WHERE trello_id = 't9201'")
                .getFirst()
                .get("attachment_id"))
        .isNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — INSERT dans attachment, UPDATE de name, thumb_key, preview_key, INSERT dans"
          + " activity à cinq colonnes (external_actor NULL) : autorisés")
  void allowedWrites() throws SQLException {
    try (Connection c = AttachmentDatabase.attachmentConnection();
        Statement s = c.createStatement()) {
      s.executeUpdate(
          "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at,"
              + " card_id) VALUES (9301, 'a.pdf', '2026/12/"
              + HEX
              + "/a.pdf', 'application/pdf',"
              + " 2, '2026-12-01 10:00:00', 9101)");
      assertThat(
              s.executeUpdate(
                  "UPDATE taskora.attachment SET name = 'b.pdf', thumb_key = NULL, preview_key ="
                      + " NULL WHERE id = 9301"))
          .isEqualTo(1);
      assertThat(
              s.executeUpdate(
                  "INSERT INTO taskora.activity (card_id, actor_id, type, data, created_at) VALUES"
                      + " (9101, 9101, 'attachment.added', '{\"name\":\"b.pdf\"}',"
                      + " '2026-12-01 10:00:00')"))
          .isEqualTo(1);
      s.execute("SELECT id, board_id, list_id, deleted_at FROM taskora.card WHERE id = 9101");
      s.execute("SELECT id, email, name, avatar_color FROM taskora.`user` WHERE id = 9101");
    }
    List<Map<String, Object>> rows =
        AttachmentDatabase.query(
            "SELECT external_actor FROM taskora.activity WHERE card_id = 9101 AND type ="
                + " 'attachment.added'");
    assertThat(rows).hasSize(1);
    assertThat(rows.getFirst().get("external_actor")).isNull();
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — schéma technique attachment : création, modification et suppression de"
          + " table autorisées (Flyway)")
  void technicalSchema() {
    assertThatCode(
            () -> {
              try (Connection c = AttachmentDatabase.attachmentConnection();
                  Statement s = c.createStatement()) {
                s.execute("CREATE TABLE attachment.it_probe (id INT PRIMARY KEY)");
                s.execute("ALTER TABLE attachment.it_probe ADD COLUMN v INT");
                s.execute("INSERT INTO attachment.it_probe (id, v) VALUES (1, 2)");
                s.execute("DELETE FROM attachment.it_probe");
              }
            })
        .doesNotThrowAnyException();
    AttachmentDatabase.rootExecute(List.of("DROP TABLE attachment.it_probe"));
  }
}
