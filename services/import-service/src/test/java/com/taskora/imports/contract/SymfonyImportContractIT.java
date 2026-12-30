package com.taskora.imports.contract;

import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.domain.trello.TrelloExportParser;
import com.taskora.imports.support.CommandProjection;
import com.taskora.imports.support.FakeBoard;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-RETRAIT-015 — les exports importés par import-service sur la base de départ <b>écrite par
 * Symfony</b> donnent les réponses et les lignes que Symfony a données
 * (contract-golden/symfony-import.json).
 */
class SymfonyImportContractIT extends ImportWebTestBase {

  @Test
  @DisplayName(
      "SC-RETRAIT-015 SC-IMPORT-019 — import : mêmes statut, rapport et lignes que Symfony sur"
          + " chaque export")
  void importMatchesSymfony() throws Exception {
    JsonNode golden = Golden.read("symfony-import.json");
    JsonNode importer = golden.get("importer");
    String token = Jwt.identity(importer.get("email").asString(), importer.get("id").asInt());
    try (Connection db = ImportDatabase.rootConnection()) {
      Golden.load(db, golden.get("dataset"));
    }
    ImportCorpus.Rows rows =
        new ImportCorpus.Rows() {
          @Override
          public void expect(String label) {
            BOARD.reset();
            JsonNode links = golden.get("observations").path(label).path("lignes").get("cardLinks");
            if (links != null) {
              BOARD.script(FakeBoard.Reply.created(77, links.asInt()));
            }
          }

          @Override
          public Map<String, Object> of(long board, int[] links) {
            TrelloImportCommand command =
                Golden.JSON.readValue(BOARD.requests().getLast().body(), TrelloImportCommand.class);
            Map<String, Object> projection =
                CommandProjection.project(new TrelloExportParser.Parsed(command, emptyReport()));
            links[0] =
                Math.toIntExact((Long) ((Map<?, ?>) projection.get("report")).get("cardLinks"));
            return projection;
          }
        };
    Golden.assertSame(
        Golden.dRetraitLots(golden.get("observations")),
        ImportCorpus.run("http://localhost:" + port, token, rows));
  }

  /** Le rapport comparé est celui de la réponse HTTP ; la projection n'en tire que les liens. */
  private static ImportReport emptyReport() {
    return new ImportReport(
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), 1);
  }
}
