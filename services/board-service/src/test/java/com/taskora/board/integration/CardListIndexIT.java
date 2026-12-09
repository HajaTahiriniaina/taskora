package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-045 (mineur 1, revue T4 boucle 2) — {@code JdbcCardCommands} impose {@code card FORCE
 * INDEX (IDX_161498D33DAE168B)} au décompte et au décalage d'une liste (B-ADR-4) ; si l'index
 * manquait ou portait d'autres colonnes, MariaDB répondrait 1176 (500). Contrôle sur le schéma des
 * IT ({@code schema/taskora-schema.sql}, régénéré depuis les migrations Doctrine) que l'index
 * existe sur {@code card} et ne porte que {@code list_id}.
 *
 * <p>Le nom est un littéral : la constante {@code JdbcCardCommands.BY_LIST} est privée, son nom
 * d'index ne peut pas être lu depuis le test ; si le nom change dans le code, ce test doit changer
 * avec lui.
 */
class CardListIndexIT {
  private static final String FORCED_INDEX = "IDX_161498D33DAE168B";

  @Test
  @DisplayName(
      "SC-CARD-045 (m1) — l'index forcé IDX_161498D33DAE168B existe sur card et porte exactement list_id (une colonne, rang 1)")
  void forcedIndexExistsOnListIdOnly() {
    List<Map<String, Object>> columns =
        BoardDatabase.query(
            "SELECT COLUMN_NAME, SEQ_IN_INDEX FROM information_schema.STATISTICS"
                + " WHERE TABLE_SCHEMA = 'taskora' AND TABLE_NAME = 'card' AND INDEX_NAME = ?"
                + " ORDER BY SEQ_IN_INDEX",
            FORCED_INDEX);

    assertThat(columns)
        .as("index %s de taskora.card (FORCE INDEX de JdbcCardCommands)", FORCED_INDEX)
        .hasSize(1);
    assertThat(columns.getFirst().get("COLUMN_NAME")).isEqualTo("list_id");
    assertThat(((Number) columns.getFirst().get("SEQ_IN_INDEX")).intValue()).isEqualTo(1);
  }
}
