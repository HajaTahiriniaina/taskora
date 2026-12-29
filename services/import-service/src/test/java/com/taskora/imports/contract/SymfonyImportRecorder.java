package com.taskora.imports.contract;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Crée par Symfony l'importateur et ses voisins, fige les lignes écrites, puis enregistre ce que
 * l'import de Symfony répond et écrit pour chaque cas. Exécuté seulement par le workflow
 * retrait-enregistrement ({@code -Dtest=SymfonyImportRecorder}). Données synthétiques.
 */
class SymfonyImportRecorder {
  private final String symfony = Golden.property("contract.symfony.url");

  private JsonNode post(String token, String path, Object body) {
    var spec =
        given()
            .baseUri(symfony)
            .contentType("application/json; charset=UTF-8")
            .body(Golden.JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
    if (token != null) {
      spec = spec.header("Authorization", "Bearer " + token);
    }
    Response r = spec.post(path);
    assertThat(r.statusCode()).as("%s : %s", path, r.asString()).isEqualTo(201);
    return Golden.JSON.readTree(r.asByteArray());
  }

  private JsonNode register(String email, String name) {
    return post(
        null,
        "/api/auth/register",
        Map.of("name", name, "email", email, "password", "motdepasse-contrat"));
  }

  @Test
  @DisplayName("SC-RETRAIT-015 — enregistrement de l'import de Symfony")
  void record() throws Exception {
    String email = "alice@contrat-import.exemple.test";
    JsonNode owner = register(email, "Alice Martin");
    String token = owner.get("token").asString();
    long board = post(token, "/api/boards", Map.of("title", "Voisins")).get("id").asLong();
    List<String> names =
        List.of("Élodie Durand", "Bob Lemoine", "Zoë Nobody", "Chloé Trash", "Ørsted Strasse");
    for (int i = 0; i < names.size(); i++) {
      String neighbour = "voisin" + i + "@contrat-import.exemple.test";
      register(neighbour, names.get(i));
      post(token, "/api/boards/" + board + "/members", Map.of("email", neighbour));
    }
    ObjectNode golden = Golden.JSON.createObjectNode();
    ObjectNode actor = golden.putObject("importer");
    actor.put("id", owner.get("user").get("id").asLong());
    actor.put("email", email);
    try (Connection db =
        DriverManager.getConnection(
            Golden.property("contract.db.url"), "root", System.getenv("CONTRACT_DB_PASSWORD"))) {
      golden.set("dataset", Golden.dump(db));
      golden.set(
          "observations",
          ImportCorpus.run(
              symfony, token, (created, links) -> ImportSnapshot.read(db, created, links)));
    }
    Golden.write("symfony-import.json", golden);
  }
}
