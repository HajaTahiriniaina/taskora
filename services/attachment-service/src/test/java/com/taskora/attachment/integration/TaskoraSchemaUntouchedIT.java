package com.taskora.attachment.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentContextTestBase;
import com.taskora.attachment.support.AttachmentDatabase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-ATTACH-019 (critique) — le démarrage du contexte complet (Flyway compris) ne touche pas au
 * schéma {@code taskora} : empreinte {@code TABLES} + {@code COLUMNS} + {@code STATISTICS} +
 * contraintes + déclencheurs identique avant et après ; les migrations V1 à V4 vont dans le schéma
 * {@code attachment} (A-ATT-1 point 3).
 */
class TaskoraSchemaUntouchedIT extends AttachmentContextTestBase {

  @DynamicPropertySource
  static void contextProperties(DynamicPropertyRegistry r) {
    registerProperties(r, Map.of());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — empreinte du schéma taskora identique avant et après le démarrage du"
          + " contexte (Flyway compris)")
  void taskoraSchemaUnchanged() {
    assertThat(AttachmentDatabase.taskoraSchemaFingerprint())
        .isEqualTo(AttachmentDatabase.initialTaskoraFingerprint());
  }

  @Test
  @DisplayName(
      "SC-ATTACH-019 — Flyway : V1 à V4 appliquées dans le schéma attachment (historique et tables"
          + " techniques), aucun historique Flyway dans taskora")
  void flywayInAttachmentSchema() {
    List<Map<String, Object>> history =
        AttachmentDatabase.query(
            "SELECT version, success FROM attachment.flyway_schema_history WHERE version IS NOT NULL"
                + " ORDER BY installed_rank");
    assertThat(history)
        .extracting(r -> String.valueOf(r.get("version")))
        .containsExactly("1", "2", "3", "4");
    assertThat(history)
        .allSatisfy(r -> assertThat(String.valueOf(r.get("success"))).isIn("1", "true"));
    assertThat(
            AttachmentDatabase.count(
                "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'attachment'"
                    + " AND TABLE_NAME IN ('outbox_message', 'internal_event_receipt',"
                    + " 'scheduler_lock', 'import_file_receipt')"))
        .isEqualTo(4);
    assertThat(
            AttachmentDatabase.count(
                "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'taskora'"
                    + " AND TABLE_NAME LIKE 'flyway%'"))
        .isZero();
  }
}
