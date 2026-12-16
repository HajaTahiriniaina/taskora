package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.NOTIFICATION;
import static com.taskora.notification.compat.NotifCompatStack.SYMFONY;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-029 (critique, volet code T2) — deux écrivains sur {@code push_subscription} : ce que
 * notification-service crée, Symfony le liste, le retire et le désabonne, et inversement, avec les
 * mêmes {@code id} et {@code createdAt}. Aucune notification de test n'est envoyée.
 */
@Tag("compat")
class CrossWritersPushCompatTest {
  private static Account alice;
  private static Account bob;

  @BeforeAll
  static void accounts() {
    alice = NotifCompatStack.register("Alice Croisée T2");
    bob = NotifCompatStack.register("Bob Croisé T2");
  }

  private static String endpoint() {
    return "https://fcm.googleapis.com/fcm/send/t2-compat-" + UUID.randomUUID();
  }

  private static Response call(
      String backend, Account account, String method, String path, String body) {
    var spec = as(backend, account).header("Host", NotifCompatStack.HOST);
    if (body != null) {
      spec = spec.contentType("application/json").body(body);
    }
    return spec.request(method, path);
  }

  private static int subscribe(String backend, Account account, String endpoint) {
    Response r =
        call(
            backend,
            account,
            "POST",
            "/api/push/subscriptions",
            "{\"endpoint\":\""
                + endpoint
                + "\",\"keys\":{\"p256dh\":\""
                + "B".repeat(87)
                + "\",\"auth\":\""
                + "C".repeat(22)
                + "\"},\"device\":\"Croisé\"}");
    assertThat(r.statusCode()).as("abonnement par %s", backend).isEqualTo(201);
    return NotifCompatStack.json(r).get("id").asInt();
  }

  private static JsonNode device(String backend, Account account, int id) {
    Response r = call(backend, account, "GET", "/api/push", null);
    assertThat(r.statusCode()).as("liste par %s", backend).isEqualTo(200);
    for (JsonNode d : NotifCompatStack.json(r).get("devices")) {
      if (d.get("id").asInt() == id) {
        return d;
      }
    }
    return null;
  }

  @Test
  @DisplayName(
      "SC-NOTIF-029 créé par notification-service : listé à l'identique puis retiré par Symfony")
  void createdByServiceRemovedBySymfony() {
    int id = subscribe(NOTIFICATION, bob, endpoint());
    JsonNode mine = device(NOTIFICATION, bob, id);
    assertThat(mine).isNotNull();
    assertThat(device(SYMFONY, bob, id)).isEqualTo(mine);
    assertThat(call(SYMFONY, bob, "DELETE", "/api/push/devices/" + id, null).statusCode())
        .isEqualTo(204);
    assertThat(device(NOTIFICATION, bob, id)).isNull();
  }

  @Test
  @DisplayName("SC-NOTIF-029 créé par notification-service : désabonné par Symfony")
  void createdByServiceUnsubscribedBySymfony() {
    String endpoint = endpoint();
    int id = subscribe(NOTIFICATION, bob, endpoint);
    assertThat(
            call(
                    SYMFONY,
                    bob,
                    "DELETE",
                    "/api/push/subscriptions",
                    "{\"endpoint\":\"" + endpoint + "\"}")
                .statusCode())
        .isEqualTo(204);
    assertThat(device(NOTIFICATION, bob, id)).isNull();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-029 créé par Symfony : listé à l'identique, rattaché par notification-service (même"
          + " id, même createdAt), puis retiré par notification-service")
  void createdBySymfonyReattachedAndRemovedByService() {
    String endpoint = endpoint();
    int id = subscribe(SYMFONY, alice, endpoint);
    JsonNode before = device(SYMFONY, alice, id);
    assertThat(before).isNotNull();
    assertThat(device(NOTIFICATION, alice, id)).isEqualTo(before);
    assertThat(subscribe(NOTIFICATION, bob, endpoint)).isEqualTo(id);
    assertThat(device(SYMFONY, alice, id)).isNull();
    JsonNode after = device(SYMFONY, bob, id);
    assertThat(after).isNotNull();
    assertThat(after.get("createdAt")).isEqualTo(before.get("createdAt"));
    assertThat(call(NOTIFICATION, bob, "DELETE", "/api/push/devices/" + id, null).statusCode())
        .isEqualTo(204);
    assertThat(device(SYMFONY, bob, id)).isNull();
  }

  @Test
  @DisplayName("SC-NOTIF-029 créé par Symfony : désabonné par notification-service")
  void createdBySymfonyUnsubscribedByService() {
    String endpoint = endpoint();
    int id = subscribe(SYMFONY, bob, endpoint);
    assertThat(
            call(
                    NOTIFICATION,
                    bob,
                    "DELETE",
                    "/api/push/subscriptions",
                    "{\"endpoint\":\"" + endpoint + "\"}")
                .statusCode())
        .isEqualTo(204);
    assertThat(device(SYMFONY, bob, id)).isNull();
  }
}
