package com.taskora.attachment.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.AttachmentDatabase;
import com.taskora.attachment.support.T2Data;
import com.taskora.attachment.support.T2Images;
import com.taskora.attachment.support.T4Storage;
import com.taskora.attachment.support.TrelloImport;
import com.taskora.attachment.support.TrelloImport.Copy;
import com.taskora.attachment.support.TrelloImportTestBase;
import com.taskora.attachment.support.Wire;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-IMPORT-060 (critique) — transaction unique de la copie, pannes après chaque écriture. */
class TrelloImportTransactionIT extends TrelloImportTestBase {
  private static final String TRIGGER = "test_import_panne";
  private static final String RECEIPT = "attachment.import_file_receipt";

  private static final List<String> TABLES =
      List.of("taskora.attachment", "taskora.card", "taskora.comment", RECEIPT);

  @AfterEach
  void removeTriggers() {
    for (String table : TABLES) {
      if (!RECEIPT.equals(table) || TrelloImport.receiptTableExists()) {
        TrelloImport.dropTrigger(TRIGGER, table);
      }
    }
    AttachmentDatabase.rootExecute(List.of("DROP TABLE IF EXISTS attachment.test_deadlock"));
  }

  /** Une copie qui écrit tout : couverture, lien en description et en commentaire. */
  private Copy fullCopy() {
    Copy copy = Copy.of(CARD);
    copy.set("cover", "true");
    copy.set("name", "c.png");
    copy.file(T2Images.noisePng(700, 700));
    String link =
        "https://trello.com/1/cards/"
            + "a".repeat(24)
            + "/attachments/"
            + TrelloImport.trelloId(copy.fileId)
            + "/download/c.png";
    AttachmentDatabase.rootExecute(
        List.of(
            "UPDATE taskora.card SET description = 'voir " + link + "' WHERE id = " + CARD,
            "INSERT INTO taskora.comment (content, created_at, card_id, author_id) VALUES ('"
                + link
                + "', '2026-12-01 10:00:00', "
                + CARD
                + ", "
                + ALICE
                + ")"));
    return copy;
  }

  private List<?> texts() {
    return AttachmentDatabase.query(
        "SELECT content FROM taskora.comment WHERE card_id = ? ORDER BY id", CARD);
  }

  static Stream<Arguments> writes() {
    return Stream.of(
        Arguments.of("pièce jointe", "AFTER INSERT", "taskora.attachment", TrelloImport.FAIL),
        Arguments.of(
            "couverture",
            "AFTER UPDATE",
            "taskora.card",
            "IF NOT (NEW.cover_attachment_id <=> OLD.cover_attachment_id) THEN "
                + TrelloImport.FAIL
                + "; END IF"),
        Arguments.of(
            "lien de description",
            "AFTER UPDATE",
            "taskora.card",
            "IF NOT (NEW.description <=> OLD.description) THEN " + TrelloImport.FAIL + "; END IF"),
        Arguments.of("lien de commentaire", "AFTER UPDATE", "taskora.comment", TrelloImport.FAIL),
        Arguments.of("reçu inséré", "AFTER INSERT", RECEIPT, TrelloImport.FAIL));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("writes")
  @DisplayName(
      "SC-IMPORT-060 panne après l'écriture : 500, rien d'écrit, objets supprimés, rejouable")
  void failureAfterEachWrite(String label, String event, String table, String body) {
    Copy copy = fullCopy();
    State before = state();
    List<?> comments = texts();
    assertThat(TrelloImport.receiptTableExists()).as("migration V4").isTrue();
    TrelloImport.trigger(TRIGGER, event, table, body);

    Wire.Answer answer = copy.send(port);

    assertThat(answer.status()).as("%s : %s", label, answer.body()).isEqualTo(500);
    assertThat(answer.json().get("error").asString()).isEqualTo("Erreur interne du serveur.");
    assertThat(state()).isEqualTo(before);
    assertThat(texts()).isEqualTo(comments);

    TrelloImport.dropTrigger(TRIGGER, table);
    Imported result = copy(copy);
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(storage().exists(result.key())).isTrue();
    assertThat(TrelloImport.receipts(copy.fileId)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-060 interblocage à la première tentative : rejoué, une seule copie")
  void deadlockIsReplayed() {
    Copy copy = fullCopy();
    // Table non transactionnelle : le compteur survit à l'annulation de la première tentative.
    AttachmentDatabase.rootExecute(
        List.of("CREATE TABLE attachment.test_deadlock (n INT) ENGINE=MyISAM"));
    TrelloImport.trigger(
        TRIGGER,
        "AFTER INSERT",
        "taskora.attachment",
        "BEGIN INSERT INTO attachment.test_deadlock VALUES (1);"
            + " IF (SELECT COUNT(*) FROM attachment.test_deadlock) = 1 THEN"
            + " SIGNAL SQLSTATE '40001' SET MYSQL_ERRNO = 1213, MESSAGE_TEXT = 'interblocage';"
            + " END IF; END");

    Imported result = copy(copy);

    assertThat(AttachmentDatabase.count("SELECT COUNT(*) FROM attachment.test_deadlock"))
        .isEqualTo(2);
    assertThat(T2Data.rows(CARD)).hasSize(1);
    assertThat(storage().exists(result.key())).isTrue();
    assertThat(TrelloImport.receipts(copy.fileId)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-IMPORT-060 stockage en panne : 500, rien d'écrit, rejouable")
  void storageFailure() {
    Copy copy = fullCopy();
    State before = state();
    T4Storage.failing("put");

    Wire.Answer answer = copy.send(port);

    assertThat(answer.status()).as(answer.body()).isEqualTo(500);
    assertThat(state()).isEqualTo(before);
    T4Storage.reset();
    copy(copy);
  }
}
