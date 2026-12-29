package com.taskora.board.contract;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sème un tableau par l'API de Symfony, fige les lignes écrites puis les réponses de Symfony à
 * {@link BoardCorpus}. Exécuté seulement par le workflow retrait-enregistrement ({@code
 * -Dtest=SymfonyBoardRecorder}). Données synthétiques.
 */
class SymfonyBoardRecorder {
  private final String symfony = Golden.property("contract.symfony.url");
  private final Map<String, String> tokens = new LinkedHashMap<>();
  private final ObjectNode actors = Golden.JSON.createObjectNode();
  private final ObjectNode ids = Golden.JSON.createObjectNode();

  private void register(String alias, String name) {
    String email = alias + "@contrat-board.exemple.test";
    JsonNode body =
        created(
            null,
            "/api/auth/register",
            Map.of("name", name, "email", email, "password", "motdepasse-contrat"));
    tokens.put(alias, body.get("token").asString());
    ObjectNode actor = actors.putObject(alias);
    actor.put("id", body.get("user").get("id").asInt());
    actor.put("email", email);
  }

  private Response send(String who, String method, String path, Object body) {
    var spec = given().baseUri(symfony);
    if (who != null) {
      spec = spec.header("Authorization", "Bearer " + tokens.get(who));
    }
    if (body != null) {
      spec =
          spec.contentType("application/json; charset=UTF-8")
              .body(Golden.JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
    }
    Response r = spec.request(method, path);
    assertThat(r.statusCode()).as("%s %s : %s", method, path, r.asString()).isLessThan(300);
    return r;
  }

  private JsonNode created(String who, String path, Object body) {
    return Golden.JSON.readTree(send(who, "POST", path, body).asByteArray());
  }

  private int id(String who, String path, Object body) {
    return created(who, path, body).get("id").asInt();
  }

  private static int scalar(Connection db, String sql) throws Exception {
    try (Statement s = db.createStatement();
        ResultSet rs = s.executeQuery(sql)) {
      assertThat(rs.next()).as(sql).isTrue();
      return rs.getInt(1);
    }
  }

  private void seed(Connection db) throws Exception {
    register("alice", "Alice Contrat");
    register("bruno", "Bruno Ünal");
    register("eve", "Ève Étrangère");
    int board =
        id(
            "alice",
            "/api/boards",
            Map.of("title", "Tableau figé é \"<>&'/", "description", "Décrit 🎉"));
    ids.put("board", board);
    String b = "/api/boards/" + board;
    send(
        "alice",
        "POST",
        b + "/members",
        Map.of("email", "bruno@contrat-board.exemple.test", "role", "member"));
    send("alice", "POST", b + "/members", Map.of("email", "invite@contrat-board.exemple.test"));
    int list = id("alice", b + "/lists", Map.of("title", "Liste é"));
    ids.put("list", list);
    int other = id("alice", b + "/lists", Map.of("title", "Liste archivée"));
    int trashedList = id("alice", b + "/lists", Map.of("title", "Liste jetée"));
    int card = id("alice", "/api/lists/" + list + "/cards", Map.of("title", "Carte Riche"));
    ids.put("card", card);
    int archived = id("alice", "/api/lists/" + list + "/cards", Map.of("title", "Archivée"));
    ids.put("card_archived", archived);
    int trashed = id("alice", "/api/lists/" + list + "/cards", Map.of("title", "Jetée"));
    ids.put("card_trashed", trashed);
    id("alice", "/api/lists/" + other + "/cards", Map.of("title", "Dans liste archivée"));
    id("alice", "/api/lists/" + trashedList + "/cards", Map.of("title", "Dans liste jetée"));
    int label = id("alice", b + "/labels", Map.of("name", "Étiquette é/", "color", "#ff0000"));
    String c = "/api/cards/" + card;
    send(
        "alice",
        "PATCH",
        c,
        Map.of(
            "description",
            "<p>Riche <strong>é</strong> <a href=\"https://exemple.test/a?x=1&y=2\">lien</a>"
                + "<script>alert(1)</script> 🎉</p><ul><li>un</li></ul>",
            "dueDate",
            "2027-01-15T10:30:00+01:00",
            "priority",
            "high",
            "labelIds",
            List.of(label)));
    send(
        "alice", "POST", c + "/assignees", Map.of("userId", actors.get("bruno").get("id").asInt()));

    Map<String, Object> values = new LinkedHashMap<>();
    values.put("text", "texte é \"<>&/ 🎉");
    values.put("number", "1.5e22");
    values.put("date", "2027-02-28");
    values.put("checkbox", true);
    values.put("select", "Élevé");
    values.put("url", "https://exemple.test/chemin?q=%C3%A9&r=a/b#ancre");
    for (var v : values.entrySet()) {
      Map<String, Object> field = new LinkedHashMap<>();
      field.put("name", "Champ " + v.getKey());
      field.put("type", v.getKey());
      if ("select".equals(v.getKey())) {
        field.put(
            "options",
            List.of(Map.of("label", "Bas"), Map.of("label", "Élevé"), Map.of("label", "a/b")));
      }
      JsonNode definition = created("alice", b + "/custom-fields", field);
      int fieldId = definition.get("id").asInt();
      ids.put("field_" + v.getKey(), fieldId);
      Object value = v.getValue();
      if ("select".equals(v.getKey())) {
        // Une valeur de liste est l'identifiant de l'option, attribué par Symfony.
        value = definition.get("options").get(1).get("id").asString();
        ids.put("option_select", (String) value);
      }
      send("alice", "PUT", c + "/custom-fields/" + fieldId, Map.of("value", value));
    }

    send("alice", "POST", c + "/checklist", Map.of("content", "À faire é"));
    send("alice", "POST", c + "/checklist", Map.of("content", "Fait"));
    int open = scalar(db, "SELECT MIN(id) FROM checklist_item WHERE card_id = " + card);
    int done = scalar(db, "SELECT MAX(id) FROM checklist_item WHERE card_id = " + card);
    ids.put("item_open", open);
    send("alice", "PATCH", "/api/checklist/" + done, Map.of("done", true));

    send(
        "alice",
        "POST",
        c + "/comments",
        Map.of("content", "<p>Bonjour @Bruno é 🎉 a/b \\ \"q\"</p>"));
    ids.put("comment_plain", scalar(db, "SELECT MAX(id) FROM comment WHERE card_id = " + card));
    send("bruno", "POST", c + "/comments", Map.of("content", "Texte non HTML <pas une balise"));
    Response file =
        given()
            .baseUri(symfony)
            .header("Authorization", "Bearer " + tokens.get("alice"))
            .multiPart("file", "note é.txt", "contenu synthétique".getBytes(StandardCharsets.UTF_8))
            .post("/api/uploads");
    assertThat(file.statusCode()).isEqualTo(201);
    String url = Golden.JSON.readTree(file.asByteArray()).get("url").asString();
    send(
        "alice",
        "POST",
        c + "/comments",
        Map.of("content", "<p><a href=\"" + url + "\">note é.txt</a></p>"));

    send("alice", "POST", "/api/cards/" + archived + "/archive", null);
    send("alice", "DELETE", "/api/cards/" + trashed, null);
    send("alice", "POST", "/api/lists/" + other + "/archive", null);
    send("alice", "DELETE", "/api/lists/" + trashedList, null);
    send("alice", "POST", b + "/favorite", null);
    int gone = id("alice", "/api/boards", Map.of("title", "Tableau jeté"));
    send("alice", "DELETE", "/api/boards/" + gone, null);
  }

  /**
   * Recule d'au moins un jour les horodatages semés (aucun ne coïncide avec ceux du corpus), et
   * d'une durée propre à chaque identifiant : aucun ex aequo, donc aucun ordre laissé au hasard.
   */
  private static void backdate(Connection db) throws Exception {
    List<String> updates = new ArrayList<>();
    try (Statement s = db.createStatement();
        ResultSet rs =
            s.executeQuery(
                "SELECT c.TABLE_NAME, c.COLUMN_NAME, EXISTS(SELECT 1 FROM"
                    + " information_schema.COLUMNS i WHERE i.TABLE_SCHEMA = c.TABLE_SCHEMA AND"
                    + " i.TABLE_NAME = c.TABLE_NAME AND i.COLUMN_NAME = 'id')"
                    + " FROM information_schema.COLUMNS c"
                    + " WHERE c.TABLE_SCHEMA = 'taskora' AND c.DATA_TYPE = 'datetime'"
                    + " AND c.TABLE_NAME <> 'doctrine_migration_versions'"
                    + " AND c.COLUMN_NAME <> 'due_date'")) {
      while (rs.next()) {
        String column = "`" + rs.getString(2) + "`";
        String spread = rs.getBoolean(3) ? " - INTERVAL (100000 - id) SECOND" : "";
        updates.add(
            "UPDATE `"
                + rs.getString(1)
                + "` SET "
                + column
                + " = "
                + column
                + " - INTERVAL 1 DAY"
                + spread);
      }
    }
    try (Statement s = db.createStatement()) {
      for (String update : updates) {
        s.executeUpdate(update);
      }
    }
  }

  @Test
  @DisplayName("SC-RETRAIT-015 — enregistrement du tableau écrit par Symfony et de ses réponses")
  void record() throws Exception {
    try (Connection db =
        DriverManager.getConnection(
            Golden.property("contract.db.url"), "root", System.getenv("CONTRACT_DB_PASSWORD"))) {
      seed(db);
      backdate(db);
      ObjectNode golden = Golden.JSON.createObjectNode();
      golden.set("actors", actors);
      golden.set("ids", ids);
      ObjectNode dataset = Golden.dump(db);
      golden.set("dataset", dataset);
      golden.set("observations", BoardCorpus.run(symfony, tokens, ids, dataset, db));
      Golden.write("symfony-board.json", golden);
    }
  }
}
