package com.taskora.board.contract;

import com.taskora.board.support.ApiTestBase;
import com.taskora.board.support.BoardDatabase;
import java.sql.Connection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-RETRAIT-015 — tableau <b>écrit par Symfony</b> (lignes figées), relu puis modifié par
 * board-service seul ; chaque réponse est comparée à celle que Symfony a donnée sur ces mêmes
 * données (contract-golden/symfony-board.json).
 */
class SymfonyDataContractIT extends ApiTestBase {

  @Test
  @DisplayName(
      "SC-RETRAIT-015 SC-CARD-051 SC-COMMENT-020 SC-BOARD-023 SC-BOARD-034 SC-CARD-032 — données"
          + " écrites par Symfony : mêmes réponses à la relecture, aux écritures et en corbeille")
  void symfonyDataIsReadAndExtendedIdentically() throws Exception {
    JsonNode golden = Golden.read("symfony-board.json");
    Map<String, String> tokens = new LinkedHashMap<>();
    CLOCK.set(Instant.now());
    golden
        .get("actors")
        .properties()
        .forEach(a ->
            tokens.put(
                a.getKey(),
                TOKENS.identity(
                    a.getValue().get("email").asString(), a.getValue().get("id").asInt())));
    try (Connection db = BoardDatabase.rootConnection()) {
      Golden.load(db, golden.get("dataset"));
      Golden.assertSame(
          Golden.dRetraitLots(e31(golden.get("observations"))),
          BoardCorpus.run(
              "http://localhost:" + port, tokens, golden.get("ids"), golden.get("dataset"), db));
    }
  }

  /**
   * Écart décidé E31 (B-ADR-11) : l'échéance est en UTC. La même heure murale que Symfony, avec le
   * décalage {@code +00:00} au lieu de celui de Paris ; rien d'autre ne change.
   */
  private static JsonNode e31(JsonNode node) {
    if (node.isArray()) {
      var out = Golden.JSON.createArrayNode();
      node.forEach(n -> out.add(e31(n)));
      return out;
    }
    if (!node.isObject()) {
      return node;
    }
    var out = Golden.JSON.createObjectNode();
    for (var p : node.properties()) {
      if ("dueDate".equals(p.getKey()) && p.getValue().isString()) {
        out.put(p.getKey(), p.getValue().asString().replaceAll("\\+0[12]:00$", "+00:00"));
      } else {
        out.set(p.getKey(), e31(p.getValue()));
      }
    }
    return out;
  }
}
