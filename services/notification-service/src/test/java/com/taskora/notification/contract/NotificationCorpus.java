package com.taskora.notification.contract;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Relecture et modification, contre Symfony (enregistrement) puis contre notification-service
 * (rejeu), des notifications et abonnements écrits par Symfony (SC-NOTIF-029).
 */
final class NotificationCorpus {
  private final String base;
  private final Map<String, String> tokens;
  private final JsonNode ids;
  private final Connection db;
  private final ObjectNode observations = Golden.JSON.createObjectNode();

  private NotificationCorpus(String base, Map<String, String> tokens, JsonNode ids, Connection db) {
    this.base = base;
    this.tokens = tokens;
    this.ids = ids;
    this.db = db;
  }

  static ObjectNode run(String base, Map<String, String> tokens, JsonNode ids, Connection db)
      throws SQLException {
    NotificationCorpus c = new NotificationCorpus(base, tokens, ids, db);
    try (Statement s = db.createStatement()) {
      s.execute("ALTER TABLE taskora.push_subscription AUTO_INCREMENT = 5000");
    }
    c.play();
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

  private void observe(String label, Response r) {
    ObjectNode reply = Golden.reply(r);
    ((ObjectNode) reply.get("headers"))
        .retain(List.of("content-type", "cache-control", "www-authenticate"));
    JsonNode body = reply.get("body");
    if (body != null && body.isObject()) {
      ObjectNode object = (ObjectNode) body;
      // La clé publique VAPID est celle de la pile : seule sa présence est comparée.
      if (object.has("publicKey") && !object.get("publicKey").isNull()) {
        object.put("publicKey", "{clé}");
      }
      if (object.has("devices")) {
        object.get("devices").forEach(d -> mask((ObjectNode) d));
      }
    }
    observations.set(label, reply);
  }

  /** Les appareils abonnés pendant le corpus portent une date d'exécution. */
  private static void mask(ObjectNode device) {
    if (device.get("id").asInt() >= 5000) {
      device.put("createdAt", "{exécution}");
    }
  }

  private void send(String label, String who, String method, String path, String body) {
    RequestSpecification spec = as(who);
    if (body != null) {
      spec = spec.contentType("application/json; charset=UTF-8").body(body);
    }
    observe(label + " | " + who + " " + method + " " + path, spec.request(method, path));
  }

  private void get(String label, String who, String path) {
    send(label, who, "GET", path, null);
  }

  private void reads(String pass) {
    for (String who : List.of("alice", "bruno", "eve")) {
      get(pass, who, "/api/notifications");
      get(pass, who, "/api/notifications/unread-count");
    }
    get(pass, "bruno", "/api/push");
    get(pass, "alice", "/api/push");
  }

  /** État des abonnements : colonnes hors dates. */
  private void subscriptions(String label) throws SQLException {
    var rows = observations.putArray(label);
    try (Statement s = db.createStatement();
        var rs =
            s.executeQuery(
                "SELECT user_id, endpoint, p256dh, auth, device FROM taskora.push_subscription"
                    + " ORDER BY endpoint")) {
      while (rs.next()) {
        var row = rows.addArray();
        for (int i = 1; i <= 5; i++) {
          row.add(rs.getString(i));
        }
      }
    }
  }

  private void play() throws SQLException {
    reads("relecture");
    subscriptions("abonnements semés");
    send("IDOR", "eve", "POST", "/api/notifications/" + id("first") + "/read", null);
    send("IDOR", "eve", "DELETE", "/api/notifications/" + id("first"), null);
    send("IDOR", "alice", "DELETE", "/api/push/devices/" + id("device_bruno"), null);
    send("lecture", "bruno", "POST", "/api/notifications/" + id("first") + "/read", null);
    get("après une lecture", "bruno", "/api/notifications");
    get("après une lecture", "bruno", "/api/notifications/unread-count");
    send("lecture", "bruno", "POST", "/api/notifications/read-all", null);
    get("après tout lu", "bruno", "/api/notifications");
    send("suppression", "bruno", "DELETE", "/api/notifications/" + id("first"), null);
    send("suppression", "bruno", "DELETE", "/api/notifications/" + id("first"), null);
    get("après suppression", "bruno", "/api/notifications");
    // Même navigateur qu'un abonnement écrit par Symfony : mise à jour, puis changement de compte.
    String again =
        "{\"endpoint\":\"https://fcm.googleapis.com/fcm/send/contrat-bruno-1\",\"keys\":"
            + "{\"p256dh\":\"BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA\",\"auth\":\"tBHItJI5svbpez7KI4CCXg\"},"
            + "\"device\":\"Appareil é renommé\"}";
    send("réabonnement", "bruno", "POST", "/api/push/subscriptions", again);
    send("changement de compte", "alice", "POST", "/api/push/subscriptions", again);
    subscriptions("abonnements après réabonnement");
    send(
        "désabonnement",
        "alice",
        "DELETE",
        "/api/push/subscriptions",
        "{\"endpoint\":\"https://fcm.googleapis.com/fcm/send/contrat-bruno-1\"}");
    send("appareil", "bruno", "DELETE", "/api/push/devices/" + id("device_bruno"), null);
    subscriptions("abonnements après retrait");
    reads("état final");
  }
}
