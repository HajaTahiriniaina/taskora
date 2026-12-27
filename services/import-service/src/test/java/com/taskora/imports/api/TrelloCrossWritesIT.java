package com.taskora.imports.api;

import static com.taskora.imports.support.SymfonySource.extract;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.SymfonySource;
import com.taskora.imports.support.TransferTestBase;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-023 (critique), sens inverse : file commencée par import-service, finie par Symfony,
 * puis relue. Les écritures de Symfony sont celles de {@code TrelloImportFile::done} et {@code
 * ::fail}, vérifiées dans le PHP avant d'être jouées en SQL.
 */
class TrelloCrossWritesIT extends TransferTestBase {

  /** {@code TrelloImportFile::done} : statut, erreur effacée, pièce jointe. */
  private static long symfonyDone(long fileId) {
    String done =
        extract(
            SymfonySource.read("Entity/TrelloImportFile.php"),
            "function done\\(Attachment \\$attachment\\): void\\s*\\{(.*?)\\}");
    assertThat(done)
        .contains("$this->status = self::DONE;")
        .contains("$this->error = null;")
        .contains("$this->attachment = $attachment;");
    ImportDatabase.rootExecute(
        List.of(
            "INSERT INTO taskora.attachment (name, storage_key, mime_type, size, created_at,"
                + " card_id, uploader_id) SELECT name, CONCAT('2026/12/symfony/', id),"
                + " 'application/octet-stream', 7, date, card_id, uploader_id FROM"
                + " taskora.trello_import_file WHERE id = "
                + fileId));
    long attachment =
        ImportDatabase.count(
            "SELECT id FROM taskora.attachment WHERE storage_key = ?", "2026/12/symfony/" + fileId);
    set(fileId, "status = 'done', error = NULL, attachment_id = " + attachment);
    return attachment;
  }

  /** {@code nextPending}, sans notion de prise. */
  private static List<Long> symfonyPending() {
    return ImportDatabase.query(
            "SELECT id FROM taskora.trello_import_file WHERE board_id = 7001 AND status = 'pending'"
                + " ORDER BY id")
        .stream()
        .map(r -> ((Number) r.get("id")).longValue())
        .toList();
  }

  @Test
  @DisplayName(
      "SC-IMPORT-023 file commencée par import-service, finie par Symfony : relue sans écart, rien"
          + " recopié, ses échecs repris par retry")
  void startedByImportFinishedBySymfony() {
    long byImport = file(1);
    long refusedByImport = file(2);
    long limited = file(3);
    long last = file(4);
    set(limited, "error = 'délai 1'");
    trello(ok("contenu"));
    trello(2, status(404));
    trello(3, status(429));

    JsonNode first = pass();

    assertThat(first.get("done").asInt()).isEqualTo(1);
    assertThat(symfonyPending()).containsExactly(limited, last);
    assertThat(claims()).as("aucune prise ne gêne Symfony").isZero();
    Map<String, Object> importRow = row(byImport);

    // Symfony finit : le 3 copié, le 4 refusé avec son message.
    long symfonyAttachment = symfonyDone(limited);
    String message = "Introuvable sur Trello (supprimé ?)";
    assertThat(SymfonySource.read("Service/TrelloFileTransfer.php")).contains("'" + message + "'");
    set(last, "status = 'failed', error = '" + message + "'");

    JsonNode read = state();

    assertThat(read)
        .isEqualTo(
            tree(
                "{\"pending\":0,\"done\":2,\"failed\":2,\"total\":4,\"pendingBytes\":0,"
                    + "\"failures\":[{\"id\":"
                    + refusedByImport
                    + ",\"name\":\"f2.bin\",\"error\":\""
                    + message
                    + "\",\"cardId\":70010},{\"id\":"
                    + last
                    + ",\"name\":\"f4.bin\",\"error\":\""
                    + message
                    + "\",\"cardId\":70010}]}"));
    assertRow(limited, "done", null);

    retry();
    trello(2, ok("contenu"));
    int calls = ATTACHMENT.calls().size();
    JsonNode back = pass();

    assertThat(back.get("done").asInt()).isEqualTo(4);
    assertThat(ATTACHMENT.calls().subList(calls, ATTACHMENT.calls().size()))
        .extracting(c -> c.header("idempotency-key"))
        .containsExactly("trello-file-" + refusedByImport, "trello-file-" + last);
    assertThat(row(byImport)).isEqualTo(importRow);
    assertThat(((Number) row(limited).get("attachment_id")).longValue())
        .isEqualTo(symfonyAttachment);
    assertThat(attachments()).isEqualTo(4);
    assertThat(claims()).isZero();
  }
}
