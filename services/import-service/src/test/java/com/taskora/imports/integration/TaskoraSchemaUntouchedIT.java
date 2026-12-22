package com.taskora.imports.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ImportContextTestBase;
import com.taskora.imports.support.ImportDatabase;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-IMPORT-033 (critique) — après le démarrage réel du service (Flyway compris, compte {@code
 * import}) : Flyway n'a créé que le schéma {@code import}, et l'empreinte du schéma {@code taskora}
 * est celle d'avant (aucun DDL, R1).
 */
class TaskoraSchemaUntouchedIT extends ImportContextTestBase {
  @DynamicPropertySource
  static void contextProperties(DynamicPropertyRegistry r) {
    registerProperties(r, Map.of());
  }

  private static Set<String> tables(String schema) {
    return ImportDatabase.query(
            "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = ?", schema)
        .stream()
        .map(row -> String.valueOf(row.get("TABLE_NAME")))
        .collect(Collectors.toCollection(TreeSet::new));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-033 Flyway crée file_claim et son historique dans le schéma import seulement")
  void flywayOnlyInImportSchema() {
    assertThat(tables("import")).containsExactlyInAnyOrder("file_claim", "flyway_schema_history");
    assertThat(tables("taskora")).doesNotContain("file_claim", "flyway_schema_history");
    List<Map<String, Object>> columns =
        ImportDatabase.query(
            "SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_KEY FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = 'import' AND TABLE_NAME = 'file_claim' ORDER BY ORDINAL_POSITION");
    assertThat(
            columns.stream()
                .map(c ->
                    c.get("COLUMN_NAME")
                        + " "
                        + c.get("COLUMN_TYPE")
                        + " "
                        + c.get("IS_NULLABLE")
                        + " "
                        + c.get("COLUMN_KEY")))
        .containsExactly(
            "file_id int(11) NO PRI", "claimed_until datetime(3) NO ", "owner char(36) NO ");
    assertThat(
            ImportDatabase.count(
                "SELECT COUNT(*) FROM `import`.flyway_schema_history WHERE version = '1' AND success = 1"))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-033 aucun nouveau schéma, empreinte de taskora inchangée")
  void taskoraFingerprintUnchanged() {
    Set<String> schemas =
        ImportDatabase.query("SELECT SCHEMA_NAME FROM information_schema.SCHEMATA").stream()
            .map(row -> String.valueOf(row.get("SCHEMA_NAME")))
            .collect(Collectors.toCollection(TreeSet::new));
    assertThat(schemas)
        .containsExactlyInAnyOrder(
            "information_schema", "mysql", "performance_schema", "sys", "taskora", "import");
    assertThat(ImportDatabase.taskoraSchemaFingerprint())
        .isEqualTo(ImportDatabase.initialTaskoraFingerprint());
  }
}
