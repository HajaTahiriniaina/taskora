package com.taskora.identity.contract;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Enregistre ce que Symfony écrit (comptes, empreintes, jeton, réponses) pour {@link
 * SymfonyDataContractIT}. Le nom n'est pris par aucun motif de Surefire ni de Failsafe : la classe
 * ne tourne qu'avec {@code -Dtest=SymfonyIdentityRecorder}, sur la pile jetable du workflow
 * retrait-enregistrement. Données synthétiques seulement.
 */
class SymfonyIdentityRecorder {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static String property(String name) {
    String v = System.getProperty(name);
    assertThat(v).as("propriété %s", name).isNotBlank();
    return v;
  }

  @Test
  @DisplayName("SC-IDENT-010 SC-IDENT-023 — enregistrement des comptes et du jeton de Symfony")
  void record() throws Exception {
    String symfony = property("contract.symfony.url");
    List<List<String>> accounts =
        List.of(
            List.of("Alice Contrat", "alice@contrat.exemple.test", "motdepasse-contrat-1"),
            List.of("Zoé Ünal <>&\"'/", "zoe@contrat.exemple.test", "é mot de passe ünïcode 🔑 2"),
            List.of("Long Mot De Passe", "long@contrat.exemple.test", "p".repeat(100)));
    for (List<String> a : accounts) {
      Response r =
          post(
              symfony,
              "/api/auth/register",
              Map.of("name", a.getFirst(), "email", a.get(1), "password", a.get(2)));
      assertThat(r.statusCode()).as("inscription").isEqualTo(201);
    }

    ObjectNode golden = JSON.createObjectNode();
    golden.put(
        "publicKey", Files.readString(Path.of(property("contract.jwt.public"))).replace("\r", ""));
    ArrayNode users = golden.putArray("users");
    for (List<String> a : accounts) {
      ObjectNode u = users.addObject();
      u.put("plainPassword", a.get(2));
      u.set("row", row(a.get(1)));
      Response login = login(symfony, a.get(1), a.get(2));
      assertThat(login.statusCode()).isEqualTo(200);
      String token = JSON.readTree(login.asString()).get("token").asString();
      // Trois segments séparés : jeton synthétique, signé par la clé jetable de la pile.
      ArrayNode segments = u.putArray("token");
      for (String s : token.split("\\.")) {
        segments.add(s);
      }
      u.set(
          "me",
          reply(
              given().baseUri(symfony).header("Authorization", "Bearer " + token).get("/api/me")));
      u.set("loginUser", JSON.readTree(login.asString()).get("user"));
    }
    golden.set("wrongPassword", reply(login(symfony, accounts.getFirst().get(1), "faux-mot-2")));

    Path out = Path.of(property("contract.out"));
    Files.createDirectories(out);
    Files.writeString(
        out.resolve("symfony-identity.json"),
        JSON.writerWithDefaultPrettyPrinter().writeValueAsString(golden) + "\n");
  }

  private static Response post(String base, String path, Map<String, String> body) {
    return given()
        .baseUri(base)
        .contentType("application/json")
        .body(JSON.writeValueAsString(body))
        .post(path);
  }

  private static Response login(String base, String email, String password) {
    return post(base, "/api/auth/login", Map.of("email", email, "password", password));
  }

  private static JsonNode reply(Response r) {
    ObjectNode n = JSON.createObjectNode();
    n.put("status", r.statusCode());
    ObjectNode headers = n.putObject("headers");
    for (String h : List.of("Content-Type", "Cache-Control", "WWW-Authenticate")) {
      if (r.getHeader(h) != null) {
        headers.put(h, r.getHeader(h));
      }
    }
    n.set("body", JSON.readTree(r.asString()));
    return n;
  }

  private static JsonNode row(String email) throws Exception {
    try (Connection c =
            DriverManager.getConnection(
                property("contract.db.url"), "root", System.getenv("CONTRACT_DB_PASSWORD"));
        Statement s = c.createStatement();
        ResultSet rs =
            s.executeQuery(
                "SELECT id, email, name, password, avatar_color, roles,"
                    + " CAST(created_at AS CHAR) AS created_at FROM `user` WHERE email = '"
                    + email
                    + "'")) {
      assertThat(rs.next()).isTrue();
      Map<String, Object> row = new LinkedHashMap<>();
      for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
        row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
      }
      return JSON.valueToTree(row);
    }
  }
}
