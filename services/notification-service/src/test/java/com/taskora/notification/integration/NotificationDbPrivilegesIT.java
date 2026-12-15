package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.taskora.notification.support.NotificationDatabase;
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
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-NOTIF-009 (critique) — compte MariaDB {@code notification} créé par le vrai {@code
 * 10-taskora-init.sh} : droits <b>exactement</b> ceux du §3 de notification-migration.md (égalité
 * stricte des listes), refus, effets et cascades.
 */
class NotificationDbPrivilegesIT {
  private static final String GRANTEE = "'notification'@'%'";

  @BeforeAll
  static void fixture() {
    NotificationDatabase.container();
    NotificationDatabase.rootExecute(
        List.of(
            "DELETE FROM taskora.`user` WHERE email LIKE '%@notif-it.exemple.test'",
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles, created_at)"
                + " VALUES (9101, 'alice@notif-it.exemple.test', 'Alice', 'hash-factice',"
                + " '#6366f1', '[]', '2026-12-01 10:00:00'), (9102, 'bob@notif-it.exemple.test',"
                + " 'Bob', 'hash-factice', '#6366f1', '[]', '2026-12-01 10:00:00')",
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id)"
                + " VALUES (9101, 'Tableau', 'blue', '2026-12-01 10:00:00', 9101)",
            "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (9101, 'Liste',"
                + " 1, 9101)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at,"
                + " list_id, number, board_id) VALUES (9101, 'Carte', 1, 0, 'none',"
                + " '2026-12-01 10:00:00', 9101, 1, 9101)"));
  }

  private static Set<String> strings(String sql, Object... args) {
    return NotificationDatabase.query(sql, args).stream()
        .map(r -> r.values().stream().map(String::valueOf).collect(Collectors.joining(" ")))
        .collect(Collectors.toCollection(TreeSet::new));
  }

  @Test
  @DisplayName("SC-NOTIF-009 USER_PRIVILEGES : USAGE seul")
  void userPrivileges() {
    assertThat(
            strings(
                "SELECT PRIVILEGE_TYPE FROM information_schema.USER_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactly("USAGE");
  }

  @Test
  @DisplayName("SC-NOTIF-009 SCHEMA_PRIVILEGES : 8 droits sur notification, aucun ailleurs")
  void schemaPrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, PRIVILEGE_TYPE FROM information_schema.SCHEMA_PRIVILEGES"
                    + " WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "notification SELECT",
            "notification INSERT",
            "notification UPDATE",
            "notification DELETE",
            "notification CREATE",
            "notification ALTER",
            "notification INDEX",
            "notification REFERENCES");
  }

  @Test
  @DisplayName("SC-NOTIF-009 TABLE_PRIVILEGES : exactement les 8 lignes du §3")
  void tablePrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, TABLE_NAME, PRIVILEGE_TYPE FROM"
                    + " information_schema.TABLE_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "taskora notification SELECT",
            "taskora notification INSERT",
            "taskora notification DELETE",
            "taskora push_subscription SELECT",
            "taskora push_subscription INSERT",
            "taskora push_subscription DELETE",
            "taskora internal_event_receipt SELECT",
            "taskora internal_event_receipt INSERT");
  }

  @Test
  @DisplayName("SC-NOTIF-009 COLUMN_PRIVILEGES : exactement les 14 lignes du §3")
  void columnPrivileges() {
    assertThat(
            strings(
                "SELECT TABLE_SCHEMA, TABLE_NAME, COLUMN_NAME, PRIVILEGE_TYPE FROM"
                    + " information_schema.COLUMN_PRIVILEGES WHERE GRANTEE = ?",
                GRANTEE))
        .containsExactlyInAnyOrder(
            "taskora notification is_read UPDATE",
            "taskora push_subscription user_id UPDATE",
            "taskora push_subscription p256dh UPDATE",
            "taskora push_subscription auth UPDATE",
            "taskora push_subscription device UPDATE",
            "taskora push_subscription last_success_at UPDATE",
            "taskora board id SELECT",
            "taskora board title SELECT",
            "taskora card id SELECT",
            "taskora card board_id SELECT",
            "taskora user id SELECT",
            "taskora user email SELECT",
            "taskora user name SELECT",
            "taskora user avatar_color SELECT");
  }

  private static SQLException refusal(String sql) {
    return catchThrowableOfType(
        SQLException.class,
        () -> {
          try (Connection c = NotificationDatabase.notificationConnection();
              Statement s = c.createStatement()) {
            s.execute(sql);
          }
        });
  }

  @ParameterizedTest(name = "{1} : {0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "UPDATE taskora.notification SET message = 'x' WHERE id = 0|1143",
        "UPDATE taskora.notification SET recipient_id = 9101 WHERE id = 0|1143",
        "UPDATE taskora.notification SET created_at = NOW() WHERE id = 0|1143",
        "UPDATE taskora.push_subscription SET kind = 'x' WHERE id = 0|1143",
        "UPDATE taskora.push_subscription SET created_at = NOW() WHERE id = 0|1143",
        "UPDATE taskora.push_subscription SET endpoint = 'x' WHERE id = 0|1143",
        "UPDATE taskora.push_subscription SET endpoint_hash = 'x' WHERE id = 0|1143",
        "UPDATE taskora.internal_event_receipt SET type = 'x' WHERE event_id = 'x'|1142",
        "DELETE FROM taskora.internal_event_receipt WHERE event_id = 'x'|1142",
        "SELECT password FROM taskora.`user`|1143",
        "SELECT roles FROM taskora.`user`|1143",
        "SELECT deleted_at FROM taskora.card|1143",
        "SELECT list_id FROM taskora.card|1143",
        "SELECT deleted_at FROM taskora.board|1143",
        "SELECT description FROM taskora.board|1143",
        "SELECT * FROM taskora.board_member|1142",
        "SELECT * FROM taskora.board_list|1142",
        "SELECT * FROM taskora.comment|1142",
        "SELECT * FROM taskora.attachment|1142",
        "SELECT * FROM taskora.activity|1142",
        "SELECT * FROM taskora.invitation|1142",
        "INSERT INTO taskora.board (title, background, created_at, owner_id) VALUES ('x', 'blue',"
            + " NOW(), 9101)|1142",
        "UPDATE taskora.card SET title = 'x' WHERE id = 9101|1142",
        "DELETE FROM taskora.`user` WHERE id = 0|1142",
        "CREATE TABLE taskora.x (id INT)|1142",
        "ALTER TABLE taskora.notification ADD COLUMN x INT|1142",
        "CREATE INDEX x ON taskora.notification (type)|1142",
        "DROP TABLE taskora.notification|1142",
        "TRUNCATE TABLE taskora.notification|1142",
        "CREATE DATABASE x|1044"
      })
  @DisplayName("SC-NOTIF-009 opérations interdites refusées")
  void refusals(String sql, int code) {
    // Le compte doit d'abord pouvoir se connecter : sinon le refus ne prouverait rien.
    assertThat((Throwable) refusal("SELECT 1")).as("connexion du compte notification").isNull();
    SQLException e = refusal(sql);
    assertThat((Throwable) e).as("refus attendu : %s", sql).isNotNull();
    assertThat(e.getErrorCode()).as(e.getMessage()).isEqualTo(code);
  }

  @Test
  @DisplayName("SC-NOTIF-009 schéma notification : DDL de Flyway permis, DROP refusé")
  void technicalSchema() throws SQLException {
    try (Connection c = NotificationDatabase.notificationConnection();
        Statement s = c.createStatement()) {
      s.execute("CREATE TABLE notification.it_probe (id INT PRIMARY KEY)");
      s.execute("ALTER TABLE notification.it_probe ADD COLUMN v INT");
      s.execute("INSERT INTO notification.it_probe (id, v) VALUES (1, 2)");
      s.execute("DELETE FROM notification.it_probe");
    }
    SQLException e = refusal("DROP TABLE notification.it_probe");
    NotificationDatabase.rootExecute(List.of("DROP TABLE IF EXISTS notification.it_probe"));
    assertThat((Throwable) e).isNotNull();
    assertThat(e.getErrorCode()).isEqualTo(1142);
  }

  private static final String INSERT_DEVICE =
      "INSERT INTO taskora.push_subscription (user_id, kind, endpoint, endpoint_hash, p256dh,"
          + " auth, device, created_at, last_success_at) VALUES (%d, 'web', 'https://x.test/1',"
          + " '%s', 'p', 'a', %s, NOW(), NULL)";

  @Test
  @DisplayName("SC-NOTIF-009 écritures permises sans droit sur les tables parentes")
  void allowedWrites() throws SQLException {
    try (Connection c = NotificationDatabase.notificationConnection();
        Statement s = c.createStatement()) {
      s.executeUpdate(
          "INSERT INTO taskora.notification (recipient_id, actor_id, type, message, is_read,"
              + " created_at, board_id, card_id) VALUES (9101, 9102, 'card_due', 'm', 0, NOW(),"
              + " 9101, 9101)");
      assertThat(
              s.executeUpdate(
                  "UPDATE taskora.notification SET is_read = 1 WHERE recipient_id = 9101"))
          .isPositive();
      s.executeUpdate(String.format(INSERT_DEVICE, 9102, "c".repeat(64), "'Nav'"));
      s.executeUpdate(
          "UPDATE taskora.push_subscription SET user_id = 9102, p256dh = 'q', auth = 'b', device ="
              + " NULL, last_success_at = NOW() WHERE user_id = 9102");
      s.executeUpdate(
          "INSERT INTO taskora.internal_event_receipt (event_id, type, received_at) VALUES"
              + " ('00000000-0000-0000-0000-000000009101', 'NotificationRequested', NOW())");
      s.execute("SELECT id, title FROM taskora.board WHERE id = 9101");
      s.execute("SELECT id, board_id FROM taskora.card WHERE id = 9101");
      s.execute("SELECT id, email, name, avatar_color FROM taskora.`user` WHERE id = 9101");
      s.executeUpdate("DELETE FROM taskora.push_subscription WHERE user_id = 9102");
    }
    SQLException duplicate =
        refusal(
            "INSERT INTO taskora.internal_event_receipt (event_id, type, received_at) VALUES"
                + " ('00000000-0000-0000-0000-000000009101', 'NotificationRequested', NOW())");
    assertThat((Throwable) duplicate).isNotNull();
    assertThat(duplicate.getErrorCode()).isEqualTo(1062);
  }

  /**
   * Abonnement d'un appareil (EN7, N-ADR-2). Constat mesuré sur MariaDB 11.8.9 : avec un droit
   * UPDATE limité à des colonnes, {@code ON DUPLICATE KEY UPDATE} est refusé (1143), même sans
   * collision. Décision du 14/12/2026 : droits inchangés ; {@code INSERT}, puis sur 1062 {@code
   * UPDATE} des seules colonnes permises, dans la même transaction.
   */
  @Test
  @DisplayName(
      "SC-NOTIF-009 appareil : INSERT, 1062, puis UPDATE des seules colonnes permises dans la même"
          + " transaction (EN7, N-ADR-2)")
  void deviceUpsert() throws SQLException {
    String cleanup =
        "DELETE FROM taskora.push_subscription WHERE endpoint_hash IN ('"
            + "a".repeat(64)
            + "', '"
            + "d".repeat(64)
            + "')";
    String row =
        "SELECT id, user_id, kind, endpoint, p256dh, auth, device, created_at FROM"
            + " taskora.push_subscription WHERE endpoint_hash = ?";
    NotificationDatabase.rootExecute(List.of(cleanup));
    Object id;
    Object createdAt;
    try (Connection c = NotificationDatabase.notificationConnection();
        Statement s = c.createStatement()) {
      s.executeUpdate(String.format(INSERT_DEVICE, 9101, "a".repeat(64), "NULL"));
      var first = NotificationDatabase.query(row, "a".repeat(64)).getFirst();
      id = first.get("id");
      createdAt = first.get("created_at");
      c.setAutoCommit(false);
      SQLException duplicate =
          catchThrowableOfType(
              SQLException.class,
              () -> s.executeUpdate(String.format(INSERT_DEVICE, 9102, "a".repeat(64), "'Nav'")));
      assertThat((Throwable) duplicate).isNotNull();
      assertThat(duplicate.getErrorCode()).as(duplicate.getMessage()).isEqualTo(1062);
      assertThat(
              s.executeUpdate(
                  "UPDATE taskora.push_subscription SET user_id = 9102, p256dh = 'q', auth = 'b',"
                      + " device = 'Nav' WHERE endpoint_hash = '"
                      + "a".repeat(64)
                      + "'"))
          .isOne();
      c.commit();
    }

    var rows = NotificationDatabase.query(row, "a".repeat(64));
    assertThat(rows).hasSize(1);
    var updated = rows.getFirst();
    assertThat(((Number) updated.get("user_id")).longValue()).isEqualTo(9102);
    assertThat(updated)
        .containsEntry("id", id)
        .containsEntry("kind", "web")
        .containsEntry("endpoint", "https://x.test/1")
        .containsEntry("p256dh", "q")
        .containsEntry("auth", "b")
        .containsEntry("device", "Nav")
        .containsEntry("created_at", createdAt);

    SQLException odku =
        refusal(
            String.format(
                INSERT_DEVICE + " ON DUPLICATE KEY UPDATE p256dh = VALUES(p256dh)",
                9101,
                "d".repeat(64),
                "NULL"));
    assertThat((Throwable) odku).isNotNull();
    assertThat(odku.getErrorCode()).as(odku.getMessage()).isEqualTo(1143);
    NotificationDatabase.rootExecute(List.of(cleanup));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-009 la suppression d'une carte, d'un tableau ou d'un compte par un autre compte"
          + " supprime les notifications liées (cascade)")
  void cascades() {
    NotificationDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.`user` (id, email, name, password, avatar_color, roles,"
                + " created_at) VALUES (9111, 'c@notif-it.exemple.test', 'C', 'h', '#000', '[]',"
                + " NOW()), (9112, 'd@notif-it.exemple.test', 'D', 'h', '#000', '[]', NOW())",
            "INSERT INTO taskora.board (id, title, background, created_at, owner_id) VALUES (9111,"
                + " 'T', 'blue', NOW(), 9101)",
            "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES (9111, 'L', 1,"
                + " 9111)",
            "INSERT INTO taskora.card (id, title, position, completed, priority, created_at,"
                + " list_id, number, board_id) VALUES (9111, 'C', 1, 0, 'none', NOW(), 9111, 1,"
                + " 9111)",
            "INSERT INTO taskora.notification (id, recipient_id, actor_id, type, message, is_read,"
                + " created_at, board_id, card_id) VALUES (9111, 9101, 9112, 'card_due', 'm', 0,"
                + " NOW(), 9111, 9111), (9112, 9101, 9112, 'board_invite', 'm', 0, NOW(), 9111,"
                + " NULL), (9113, 9111, 9112, 'member_removed', 'm', 0, NOW(), NULL, NULL), (9114,"
                + " 9101, 9112, 'member_removed', 'm', 0, NOW(), NULL, NULL)",
            "INSERT INTO taskora.push_subscription (id, user_id, kind, endpoint, endpoint_hash,"
                + " p256dh, auth, created_at) VALUES (9111, 9111, 'web', 'e', '"
                + "b".repeat(64)
                + "', 'p', 'a', NOW())"));
    String count = "SELECT COUNT(*) FROM taskora.notification WHERE id = ?";

    NotificationDatabase.rootExecute(List.of("DELETE FROM taskora.card WHERE id = 9111"));
    assertThat(NotificationDatabase.count(count, 9111)).isZero();
    assertThat(NotificationDatabase.count(count, 9112)).isOne();
    NotificationDatabase.rootExecute(List.of("DELETE FROM taskora.board WHERE id = 9111"));
    assertThat(NotificationDatabase.count(count, 9112)).isZero();
    NotificationDatabase.rootExecute(List.of("DELETE FROM taskora.`user` WHERE id = 9111"));
    assertThat(NotificationDatabase.count(count, 9113)).isZero();
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM taskora.push_subscription WHERE id = 9111"))
        .isZero();
    NotificationDatabase.rootExecute(List.of("DELETE FROM taskora.`user` WHERE id = 9112"));
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM taskora.notification WHERE id = 9114 AND actor_id IS NULL"))
        .isOne();
  }
}
