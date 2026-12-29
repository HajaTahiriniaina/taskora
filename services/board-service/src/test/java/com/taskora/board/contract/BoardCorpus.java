package com.taskora.board.contract;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Requêtes jouées à l'identique contre Symfony (enregistrement) et contre board-service (rejeu) sur
 * le jeu de données écrit par Symfony : relecture (SC-CARD-051, SC-COMMENT-020), puis écritures qui
 * prolongent ces données (SC-BOARD-023, SC-BOARD-034, SC-CARD-032).
 */
final class BoardCorpus {
  private static final Pattern DATE_TIME =
      Pattern.compile("(\\d{4}-\\d{2}-\\d{2})T(\\d{2}:\\d{2}:\\d{2})([+-]\\d{2}:\\d{2})");

  private final String base;
  private final Map<String, String> tokens;
  private final JsonNode ids;
  private final Set<String> seededTimes = new HashSet<>();
  private final ObjectNode observations = Golden.JSON.createObjectNode();

  private BoardCorpus(String base, Map<String, String> tokens, JsonNode ids, JsonNode dataset) {
    this.base = base;
    this.tokens = tokens;
    this.ids = ids;
    dataset.forEach(table ->
        table.forEach(row ->
            row.forEach(v -> {
              if (!v.isNull()) {
                seededTimes.add(v.asString());
              }
            })));
  }

  static ObjectNode run(
      String base, Map<String, String> tokens, JsonNode ids, JsonNode dataset, Connection db)
      throws SQLException {
    BoardCorpus c = new BoardCorpus(base, tokens, ids, dataset);
    c.reads("relecture");
    // Identifiants des créations identiques des deux côtés.
    try (Statement s = db.createStatement()) {
      for (String table : List.of("card", "activity", "comment")) {
        s.execute("ALTER TABLE taskora.`" + table + "` AUTO_INCREMENT = 5000");
      }
    }
    c.writes();
    c.reads("après écritures");
    c.trash();
    return c.observations;
  }

  private String id(String name) {
    return ids.get(name).asString();
  }

  private RequestSpecification as(String who) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).redirects().follow(false);
    return who == null ? spec : spec.header("Authorization", "Bearer " + tokens.get(who));
  }

  /** Les dates absentes du jeu semé sont des horodatages d'exécution. */
  private JsonNode stable(JsonNode node) {
    Matcher m = DATE_TIME.matcher(Golden.JSON.writeValueAsString(node));
    StringBuilder out = new StringBuilder();
    while (m.find()) {
      boolean seeded = seededTimes.contains(m.group(1) + " " + m.group(2));
      m.appendReplacement(
          out,
          Matcher.quoteReplacement(
              seeded ? m.group() : "{exécution}" + m.group(3).substring(0, 1)));
    }
    m.appendTail(out);
    return Golden.JSON.readTree(out.toString());
  }

  private void observe(String label, Response r) {
    ObjectNode reply = Golden.reply(r);
    // En-têtes utiles du contrat : type et politique de cache.
    ObjectNode headers = (ObjectNode) reply.get("headers");
    headers.retain(List.of("content-type", "cache-control", "www-authenticate"));
    observations.set(label, stable(reply));
  }

  private void get(String pass, String who, String path) {
    observe(pass + " | " + who + " GET " + path, as(who).get(path));
  }

  private void send(String who, String method, String path, String body) {
    RequestSpecification spec = as(who);
    if (body != null) {
      spec = spec.contentType("application/json; charset=UTF-8").body(body);
    }
    observe("écriture | " + who + " " + method + " " + path, spec.request(method, path));
  }

  private void reads(String pass) {
    String board = "/api/boards/" + id("board");
    String card = "/api/cards/" + id("card");
    get(pass, "alice", "/api/boards");
    get(pass, "alice", board);
    get(pass, "bruno", board);
    get(pass, "alice", board + "/cards?q=Riche");
    get(pass, "alice", board + "/cards?q=%C3%A9");
    get(pass, "alice", board + "/cards?cf%5B" + id("field_text") + "%5D=texte");
    get(pass, "alice", board + "/cards?cf%5B" + id("field_select") + "%5D=" + id("option_select"));
    get(pass, "alice", card);
    get(pass, "bruno", card);
    get(pass, "alice", card + "/activity");
    get(pass, "alice", "/api/lists/" + id("list") + "/cards");
    get(pass, "alice", board + "/archived");
    get(pass, "alice", board + "/archived-lists");
    get(pass, "alice", board + "/trash");
    get(pass, "alice", "/api/trash/boards");
    get(pass, "eve", board);
    get(pass, "eve", card);
    get(pass, "eve", "/api/boards");
    observe(pass + " | sans jeton GET " + board, as(null).get(board));
  }

  private void writes() {
    String card = "/api/cards/" + id("card");
    // Numérotation : la carte créée prend le numéro qui suit ceux écrits par Symfony.
    send("alice", "POST", "/api/lists/" + id("list") + "/cards", "{\"title\":\"Après relecture\"}");
    send("bruno", "PATCH", "/api/checklist/" + id("item_open"), "{\"done\":true}");
    send(
        "alice",
        "PUT",
        card + "/custom-fields/" + id("field_text"),
        "{\"value\":\"texte modifié é/\\\"\"}");
    send(
        "alice",
        "PATCH",
        card,
        "{\"title\":\"Titre modifié\",\"dueDate\":\"2027-03-01T08:00:00+01:00\"}");
    send("alice", "DELETE", "/api/comments/" + id("comment_plain"), null);
    send("alice", "POST", "/api/cards/" + id("card_archived") + "/restore", null);
    send("alice", "POST", "/api/trash/cards/" + id("card_trashed") + "/restore", null);
  }

  /** Corbeille transitive d'un tableau écrit par Symfony, puis restauration. */
  private void trash() {
    String board = "/api/boards/" + id("board");
    send("alice", "DELETE", board, null);
    get("corbeille", "bruno", board);
    get("corbeille", "bruno", "/api/cards/" + id("card"));
    get("corbeille", "bruno", "/api/lists/" + id("list") + "/cards");
    send("alice", "POST", "/api/trash/boards/" + id("board") + "/restore", null);
    get("restauré", "bruno", board);
  }
}
