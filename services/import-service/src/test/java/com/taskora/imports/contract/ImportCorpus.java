package com.taskora.imports.contract;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import tools.jackson.databind.node.ObjectNode;

/**
 * SC-IMPORT-019 : les mêmes exports envoyés à Symfony (enregistrement) puis à import-service
 * (rejeu) sur la même base de départ ; statut, rapport et lignes du tableau créé. Les divergences
 * nommées (EI2, EI3, ID1, ID3 à ID8) restent prouvées par les tests propres au service.
 */
final class ImportCorpus {
  private static final String LARGE = "large-5000";

  private ImportCorpus() {}

  static ObjectNode run(String base, String token, long importer, Connection db)
      throws SQLException {
    ObjectNode observations = Golden.JSON.createObjectNode();
    for (ImportCases.Case c : ImportCases.corpus()) {
      if (!c.compared()) {
        continue;
      }
      Instant before = Instant.now();
      Response r = send(base, token, c);
      ImportSnapshot.Window window = ImportSnapshot.Window.around(before, Instant.now());
      ObjectNode reply = Golden.reply(r);
      ((ObjectNode) reply.get("headers")).retain(List.of("content-type", "cache-control"));
      if (r.statusCode() == 201) {
        ObjectNode body = (ObjectNode) reply.get("body");
        long board = body.get("boardId").asLong();
        body.put("boardId", "{tableau}");
        ObjectNode result = reply.putObject("lignes");
        var tables = ImportSnapshot.read(db, board, importer, window);
        if (LARGE.equals(c.label())) {
          // 5 000 cartes : empreinte et nombre de lignes par table.
          tables
              .properties()
              .forEach(t ->
                  result.put(
                      t.getKey(),
                      t.getValue().size()
                          + " sha256:"
                          + Golden.sha256(
                              Golden.JSON
                                  .writeValueAsString(sorted(t.getValue()))
                                  .getBytes(StandardCharsets.UTF_8))));
        } else {
          result.set("tables", tables);
        }
      }
      observations.set(c.label() + " (" + c.route() + ")", reply);
    }
    return observations;
  }

  /** Champs triés : l'empreinte ne dépend pas de l'ordre des colonnes. */
  private static tools.jackson.databind.JsonNode sorted(tools.jackson.databind.JsonNode node) {
    if (node.isArray()) {
      var out = Golden.JSON.createArrayNode();
      node.forEach(n -> out.add(sorted(n)));
      return out;
    }
    if (!node.isObject()) {
      return node;
    }
    var out = Golden.JSON.createObjectNode();
    node.propertyNames().stream().sorted().forEach(n -> out.set(n, sorted(node.get(n))));
    return out;
  }

  private static Response send(String base, String token, ImportCases.Case c) {
    RequestSpecification spec = given().baseUri(base).header("Authorization", "Bearer " + token);
    return switch (c.route()) {
      case IMPORT ->
          spec.multiPart("file", "export.json", c.body().get(), "application/json")
              .post("/api/import/trello");
      case NO_FILE ->
          spec.multiPart("autre", "export.json", c.body().get(), "application/json")
              .post("/api/import/trello");
      case CHECK ->
          spec.contentType("application/json")
              .body(c.body().get())
              .post("/api/import/trello/check");
    };
  }
}
