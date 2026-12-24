package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ApiTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-IMPORT-044 — {@code board.import_receipt}, migration V3 (I-ADR-10 point 5). */
class ImportReceiptSchemaIT extends ApiTestBase {

  @Test
  @DisplayName("SC-IMPORT-044 — colonnes, types, nullabilité et clé primaire de import_receipt")
  void columns() {
    List<Map<String, Object>> columns =
        query(
            "SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_KEY FROM information_schema.COLUMNS"
                + " WHERE TABLE_SCHEMA = 'board' AND TABLE_NAME = 'import_receipt'"
                + " ORDER BY ORDINAL_POSITION");
    assertThat(
            columns.stream()
                .map(c ->
                    c.get("COLUMN_NAME")
                        + " "
                        + String.valueOf(c.get("COLUMN_TYPE")).replaceAll("int\\(\\d+\\)", "int")
                        + " "
                        + c.get("IS_NULLABLE")))
        .containsExactly(
            "idempotency_key char(36) NO",
            "command_sha256 char(64) NO",
            "board_id int YES",
            "card_links int YES",
            "created_at datetime(6) NO");
    assertThat(columns.getFirst().get("COLUMN_KEY")).isEqualTo("PRI");
  }
}
