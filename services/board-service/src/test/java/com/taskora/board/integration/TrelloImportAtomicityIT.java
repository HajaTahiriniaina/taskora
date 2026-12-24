package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * SC-IMPORT-004, 020, 043 — une seule transaction. La panne est provoquée par un déclencheur
 * MariaDB posé en root sur la table de chaque étape d'écriture d'I-ADR-10 : indépendant du code.
 */
class TrelloImportAtomicityIT extends ImportApiTestBase {

  @AfterEach
  void removeFaults() {
    BoardDatabase.rootExecute(
        List.of(
            "DROP TRIGGER IF EXISTS taskora.it_fault",
            "DROP TRIGGER IF EXISTS board.it_fault",
            "DROP TABLE IF EXISTS board.it_fault_counter"));
  }

  private static void fail(String event, String table, String condition) {
    String[] name = table.split("\\.");
    assertThat(tableExists(name[0], name[1])).as("table %s présente", table).isTrue();
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TRIGGER "
                + name[0]
                + ".it_fault BEFORE "
                + event
                + " ON "
                + table
                + " FOR EACH ROW BEGIN IF "
                + condition
                + " THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'panne de test'; END IF; END"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "INSERT, board.import_receipt",
    "INSERT, taskora.board",
    "INSERT, taskora.board_member",
    "INSERT, taskora.label",
    "INSERT, taskora.board_list",
    "INSERT, taskora.card",
    "INSERT, taskora.card_label",
    "INSERT, taskora.card_assignee",
    "INSERT, taskora.checklist_item",
    "INSERT, taskora.comment",
    "INSERT, taskora.activity",
    "INSERT, taskora.trello_import_file",
    "UPDATE, taskora.card",
    "INSERT, board.outbox_message",
    "UPDATE, board.import_receipt",
  })
  @DisplayName(
      "SC-IMPORT-043 / SC-IMPORT-004 / SC-IMPORT-020 — panne à une étape d'écriture : 500, aucune ligne (outbox et reçu compris), même clé réutilisable")
  void faultLeavesNothing(String event, String table) {
    Map<String, Object> before = everything();
    fail(event, table, "TRUE");
    String key = key();
    byte[] body = ImportCommands.bytes(ImportCommands.small());
    assertError(apply(key, body), 500, "Erreur interne du serveur.");
    assertNothingWritten(before);
    removeFaults();
    created(apply(key, body));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-043 — panne au milieu d'un lot de cartes (la 700e de 1 200) : aucune ligne")
  void faultInSecondBatch() {
    Map<String, Object> before = everything();
    fail("INSERT", "taskora.card", "NEW.number = 700");
    assertError(apply(ImportCommands.large(1_200, 10)), 500, "Erreur interne du serveur.");
    assertNothingWritten(before);
  }

  @Test
  @DisplayName("SC-IMPORT-043 — interblocage (1213) sur les cartes : rejoué, un seul tableau, 201")
  void deadlockReplayed() {
    BoardDatabase.rootExecute(
        List.of(
            "CREATE TABLE board.it_fault_counter (n INT NOT NULL) ENGINE=MyISAM",
            "INSERT INTO board.it_fault_counter VALUES (1)",
            "CREATE TRIGGER taskora.it_fault BEFORE INSERT ON taskora.card FOR EACH ROW BEGIN"
                + " IF (SELECT n FROM board.it_fault_counter) > 0 THEN"
                + " UPDATE board.it_fault_counter SET n = n - 1;"
                + " SIGNAL SQLSTATE '40001' SET MYSQL_ERRNO = 1213, MESSAGE_TEXT = 'interblocage de test';"
                + " END IF; END"));
    int board = created(apply(ImportCommands.small()));
    assertThat(count("SELECT n FROM board.it_fault_counter")).as("panne déclenchée").isZero();
    assertThat(boardsNamed("Petit import")).isEqualTo(1);
    assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE board_id = ?", board)).isEqualTo(2);
    assertThat(outbox()).hasSize(1);
    assertThat(receipts()).isEqualTo(1);
  }
}
