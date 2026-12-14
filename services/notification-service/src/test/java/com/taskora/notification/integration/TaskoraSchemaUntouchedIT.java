package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotificationContextTestBase;
import com.taskora.notification.support.NotificationDatabase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-NOTIF-009 (critique) — le démarrage (Flyway compris) ne touche pas au schéma {@code taskora} ;
 * les migrations V1 et V2 (N-ADR-6) vont dans le schéma {@code notification}.
 */
class TaskoraSchemaUntouchedIT extends NotificationContextTestBase {

  @DynamicPropertySource
  static void contextProperties(DynamicPropertyRegistry r) {
    registerProperties(r, Map.of());
  }

  private static List<String> columns(String schema, String table) {
    return NotificationDatabase.query(
            "SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_COMMENT FROM"
                + " information_schema.COLUMNS WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ?"
                + " ORDER BY ORDINAL_POSITION",
            schema,
            table)
        .stream()
        .map(r -> r.values().stream().map(String::valueOf).reduce((a, b) -> a + " " + b).orElse(""))
        .toList();
  }

  @Test
  @DisplayName("SC-NOTIF-009 empreinte du schéma taskora identique avant et après le démarrage")
  void taskoraSchemaUnchanged() {
    assertThat(NotificationDatabase.taskoraSchemaFingerprint())
        .isEqualTo(NotificationDatabase.initialTaskoraFingerprint());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-009 Flyway ne crée que le schéma notification : V1 push_delivery, V2"
          + " scheduler_lock")
  void flywayInNotificationSchema() {
    List<Map<String, Object>> history =
        NotificationDatabase.query(
            "SELECT version, success FROM notification.flyway_schema_history WHERE version IS NOT"
                + " NULL ORDER BY installed_rank");
    assertThat(history).extracting(r -> String.valueOf(r.get("version"))).containsExactly("1", "2");
    assertThat(history)
        .allSatisfy(r -> assertThat(String.valueOf(r.get("success"))).isIn("1", "true"));
    assertThat(columns("notification", "push_delivery"))
        .extracting(c -> c.split(" ")[0])
        .containsExactly(
            "id",
            "delivery_id",
            "user_id",
            "subscription_id",
            "payload",
            "status",
            "attempts",
            "available_at",
            "created_at",
            "expires_at",
            "last_error");
    assertThat(columns("notification", "push_delivery"))
        .filteredOn(c -> c.contains("datetime"))
        .hasSize(3)
        .allSatisfy(c -> assertThat(c).contains("datetime(6)").endsWith("UTC"));
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA ="
                    + " 'notification' AND TABLE_NAME = 'push_delivery' AND INDEX_NAME ="
                    + " 'idx_push_delivery_due'"))
        .isEqualTo(2);
    assertThat(columns("notification", "scheduler_lock"))
        .extracting(c -> c.split(" ")[0])
        .containsExactly("name", "lock_until", "locked_at", "locked_by");
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE"
                    + " CONSTRAINT_SCHEMA = 'notification'"))
        .isZero();
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'taskora'"
                    + " AND TABLE_NAME LIKE 'flyway%'"))
        .isZero();
  }
}
