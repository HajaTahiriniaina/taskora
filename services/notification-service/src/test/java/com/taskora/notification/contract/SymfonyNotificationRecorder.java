package com.taskora.notification.contract;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fait créer par Symfony des notifications et des abonnements, les fige, puis enregistre ses
 * réponses à {@link NotificationCorpus}. Exécuté seulement par le workflow retrait-enregistrement
 * ({@code -Dtest=SymfonyNotificationRecorder}). Données synthétiques.
 */
class SymfonyNotificationRecorder {
  private final String symfony = Golden.property("contract.symfony.url");
  private final Map<String, String> tokens = new LinkedHashMap<>();
  private final ObjectNode actors = Golden.JSON.createObjectNode();

  private JsonNode send(String who, String method, String path, Object body) {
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
    byte[] bytes = r.asByteArray();
    return bytes.length == 0 ? null : Golden.JSON.readTree(bytes);
  }

  private void register(String alias, String name) {
    String email = alias + "@contrat-notif.exemple.test";
    JsonNode body =
        send(
            null,
            "POST",
            "/api/auth/register",
            Map.of("name", name, "email", email, "password", "motdepasse-contrat"));
    tokens.put(alias, body.get("token").asString());
    ObjectNode actor = actors.putObject(alias);
    actor.put("id", body.get("user").get("id").asInt());
    actor.put("email", email);
  }

  private int subscribe(String who, String suffix, String device) {
    return send(
            who,
            "POST",
            "/api/push/subscriptions",
            Map.of(
                "endpoint",
                "https://fcm.googleapis.com/fcm/send/contrat-" + suffix,
                "keys",
                Map.of(
                    "p256dh",
                    "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA",
                    "auth",
                    "tBHItJI5svbpez7KI4CCXg"),
                "device",
                device))
        .get("id")
        .asInt();
  }

  @Test
  @DisplayName("SC-RETRAIT-015 — enregistrement des notifications et abonnements de Symfony")
  void record() throws Exception {
    register("alice", "Alice Contrat é \"<>&");
    register("bruno", "Bruno Contrat");
    register("eve", "Ève Étrangère");
    int board =
        send("alice", "POST", "/api/boards", Map.of("title", "Tableau é \"<>&'/ 🎉"))
            .get("id")
            .asInt();
    send(
        "alice",
        "POST",
        "/api/boards/" + board + "/members",
        Map.of("email", "bruno@contrat-notif.exemple.test"));
    int list =
        send("alice", "POST", "/api/boards/" + board + "/lists", Map.of("title", "Liste"))
            .get("id")
            .asInt();
    int card =
        send("alice", "POST", "/api/lists/" + list + "/cards", Map.of("title", "Carte é/"))
            .get("id")
            .asInt();
    send(
        "alice",
        "POST",
        "/api/cards/" + card + "/assignees",
        Map.of("userId", actors.get("bruno").get("id").asInt()));
    for (String content : List.of("<p>Premier é 🎉 a/b</p>", "<p>" + "long ".repeat(80) + "</p>")) {
      send("alice", "POST", "/api/cards/" + card + "/comments", Map.of("content", content));
    }
    ObjectNode ids = Golden.JSON.createObjectNode();
    ids.put("device_bruno", subscribe("bruno", "bruno-2", "Second é"));
    subscribe("bruno", "bruno-1", "Premier");
    subscribe("alice", "alice-1", "Poste d’Alice");

    JsonNode mine = send("bruno", "GET", "/api/notifications", null);
    JsonNode items = mine.isArray() ? mine : mine.get("items");
    assertThat(items.size()).as("notifications de Bruno").isGreaterThanOrEqualTo(3);
    ids.put("first", items.get(0).get("id").asInt());

    try (Connection db =
        DriverManager.getConnection(
            Golden.property("contract.db.url"), "root", System.getenv("CONTRACT_DB_PASSWORD"))) {
      // Aucun ex aequo dans le jeu figé : entre deux dates égales, Symfony n'a pas d'ordre défini
      // et
      // notification-service rend id décroissant (N-DV-8, décision R-N8, couverte à part).
      try (var s = db.createStatement()) {
        for (String table : List.of("notification", "push_subscription")) {
          s.execute(
              "UPDATE taskora."
                  + table
                  + " SET created_at = created_at - INTERVAL (1000 - id) MINUTE");
        }
      }
      ObjectNode golden = Golden.JSON.createObjectNode();
      golden.set("actors", actors);
      golden.set("ids", ids);
      golden.set("dataset", Golden.dump(db));
      golden.set("observations", NotificationCorpus.run(symfony, tokens, ids, db));
      Golden.write("symfony-notification.json", golden);
    }
  }
}
