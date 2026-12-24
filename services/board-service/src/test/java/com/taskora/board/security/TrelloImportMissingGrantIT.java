package com.taskora.board.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Décision de Paul du 23/12 : droit {@code INSERT} sur {@code trello_import_file} absent alors que
 * la commande contient des fichiers → 500 (jamais 503 : import-service rejouerait pour rien), rien
 * d'écrit, {@code ERROR} sans donnée.
 */
@ExtendWith(OutputCaptureExtension.class)
class TrelloImportMissingGrantIT extends ImportApiTestBase {
  private static final String MARK = "valeur-sentinelle-droit";

  @Test
  @DisplayName(
      "SC-IMPORT-020 / SC-IMPORT-043 — droit INSERT sur trello_import_file absent : 500, rien d'écrit, aucune donnée au journal")
  void missingInsertGrant(CapturedOutput output) {
    Map<String, Object> command = ImportCommands.small();
    command.put(
        "board", ImportCommands.obj("title", MARK, "description", MARK, "background", "ocean"));
    @SuppressWarnings("unchecked")
    Map<String, Object> file =
        (Map<String, Object>) ((List<Object>) command.get("files")).getFirst();
    file.put("name", MARK + ".pdf");
    Map<String, Object> before = everything();
    BoardDatabase.rootExecute(
        List.of("REVOKE INSERT ON `taskora`.`trello_import_file` FROM 'board'@'%'"));
    try {
      assertError(apply(command), 500, "Erreur interne du serveur.");
      assertNothingWritten(before);
      assertThat(output.getAll()).contains("ERROR").doesNotContain(MARK).doesNotContain(SECRET);
    } finally {
      // La base commune attend le droit pour le retirer après le test.
      BoardDatabase.rootExecute(
          List.of("GRANT INSERT ON `taskora`.`trello_import_file` TO 'board'@'%'"));
    }
  }
}
