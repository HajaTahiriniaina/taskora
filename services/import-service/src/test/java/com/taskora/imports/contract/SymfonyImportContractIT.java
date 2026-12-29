package com.taskora.imports.contract;

import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import com.taskora.imports.support.Jwt;
import java.sql.Connection;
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
      Golden.assertSame(
          golden.get("observations"),
          ImportCorpus.run("http://localhost:" + port, token, importer.get("id").asLong(), db));
    }
  }
}
