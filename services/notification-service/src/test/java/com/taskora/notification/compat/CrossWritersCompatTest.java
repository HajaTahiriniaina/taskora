package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.NOTIFICATION;
import static com.taskora.notification.compat.NotifCompatStack.SYMFONY;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static com.taskora.notification.compat.NotifCompatStack.lit;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-029 (critique, volet code) — deux écrivains sur la même table : ce que
 * notification-service marque lu ou supprime, Symfony le relit à l'identique, et l'inverse ; {@code
 * read-all} de l'un est vu par l'autre ; une notification insérée par un troisième écrivain (SQL,
 * comme {@code Notifier}) est vue des deux au même instant. La répétition RB4 à RB6 (retour arrière
 * de la commutation nginx) reste à Manuel. Rouge avant le code : notification-service répond 404
 * partout.
 */
@Tag("compat")
class CrossWritersCompatTest {
  private static Account bob;
  private static int base;

  @BeforeAll
  static void seed() {
    Account alice = NotifCompatStack.register("Alice Croisée T1");
    bob = NotifCompatStack.register("Bob Croisé T1");
    int[] board = NotifCompatStack.boardWithCard(alice, "Croisé");
    base = 1_000_000_000 + new Random().nextInt(900) * 1_000_000;
    List<String> sql = new ArrayList<>();
    for (int i = 1; i <= 8; i++) {
      sql.add(
          "INSERT INTO taskora.notification (id, type, message, is_read, created_at, recipient_id,"
              + " actor_id, board_id, card_id) VALUES ("
              + (base + i)
              + ", 'card_comment', "
              + lit("Croisée " + i)
              + ", 0, '2026-12-01 10:0"
              + i
              + ":00', "
              + bob.id()
              + ", "
              + alice.id()
              + ", "
              + board[0]
              + ", "
              + board[2]
              + ")");
    }
    NotifCompatStack.exec(sql.toArray(String[]::new));
  }

  private static Response get(String backend, String path) {
    return as(backend, bob).header("Host", NotifCompatStack.HOST).get(path);
  }

  private static Response call(String backend, String method, String path) {
    return as(backend, bob).header("Host", NotifCompatStack.HOST).request(method, path);
  }

  private static JsonNode item(Response list, int id) {
    for (JsonNode n : NotifCompatStack.json(list).get("items")) {
      if (n.get("id").asInt() == id) {
        return n;
      }
    }
    return null;
  }

  /** Les deux services servent exactement la même liste (aucun ex aequo dans ce jeu). */
  private static void assertBothSeeTheSame(String when) {
    Response sf = get(SYMFONY, "/api/notifications");
    Response at = get(NOTIFICATION, "/api/notifications");
    assertThat(at.statusCode()).as("%s : statut", when).isEqualTo(200);
    assertThat(NotifCompatStack.json(at))
        .as("%s : liste", when)
        .isEqualTo(NotifCompatStack.json(sf));
    assertThat(get(NOTIFICATION, "/api/notifications/unread-count").asString())
        .as("%s : unread-count", when)
        .isEqualTo(get(SYMFONY, "/api/notifications/unread-count").asString());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-029 marquée lue par notification-service, relue par Symfony à l'identique ; et l'inverse")
  void markedReadByEitherIsSeenByTheOther() {
    assertBothSeeTheSame("état initial");
    Response byService = call(NOTIFICATION, "POST", "/api/notifications/" + (base + 1) + "/read");
    assertThat(byService.statusCode()).as(byService.asString()).isEqualTo(200);
    assertThat(item(get(SYMFONY, "/api/notifications"), base + 1).get("read").asBoolean()).isTrue();
    assertBothSeeTheSame("après marquage par notification-service");
    Response bySymfony = call(SYMFONY, "POST", "/api/notifications/" + (base + 2) + "/read");
    assertThat(bySymfony.statusCode()).as(bySymfony.asString()).isEqualTo(200);
    assertThat(item(get(NOTIFICATION, "/api/notifications"), base + 2).get("read").asBoolean())
        .isTrue();
    assertBothSeeTheSame("après marquage par Symfony");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-029 supprimée par un service, absente chez l'autre (404 « Ressource introuvable. » ou"
          + " « Erreur » côté Symfony), dans les deux sens")
  void deletedByEitherIsGoneForTheOther() {
    assertThat(call(NOTIFICATION, "DELETE", "/api/notifications/" + (base + 3)).statusCode())
        .isEqualTo(204);
    assertThat(item(get(SYMFONY, "/api/notifications"), base + 3)).isNull();
    Response again = call(SYMFONY, "DELETE", "/api/notifications/" + (base + 3));
    assertThat(again.statusCode()).isEqualTo(404);
    assertThat(call(SYMFONY, "DELETE", "/api/notifications/" + (base + 4)).statusCode())
        .isEqualTo(204);
    assertThat(item(get(NOTIFICATION, "/api/notifications"), base + 4)).isNull();
    Response gone = call(NOTIFICATION, "POST", "/api/notifications/" + (base + 4) + "/read");
    assertThat(gone.statusCode()).isEqualTo(404);
    assertThat(gone.asString()).isEqualTo("{\"error\":\"Ressource introuvable.\"}");
    assertBothSeeTheSame("après suppressions croisées");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-029 read-all de notification-service vu par Symfony, puis une notification insérée par"
          + " un troisième écrivain vue des deux, puis read-all de Symfony vu par notification-service")
  void readAllIsSeenByTheOtherWriter() {
    Response byService = call(NOTIFICATION, "POST", "/api/notifications/read-all");
    assertThat(byService.asString()).isEqualTo("{\"unread\":0}");
    assertThat(get(SYMFONY, "/api/notifications/unread-count").asString())
        .isEqualTo("{\"unread\":0}");
    assertBothSeeTheSame("après read-all de notification-service");

    NotifCompatStack.exec(
        "INSERT INTO taskora.notification (id, type, message, is_read, created_at, recipient_id)"
            + " VALUES ("
            + (base + 50)
            + ", 'member_removed', 'Insérée par un autre écrivain', 0, '2026-12-02 10:00:00', "
            + bob.id()
            + ")");
    assertThat(get(NOTIFICATION, "/api/notifications/unread-count").asString())
        .isEqualTo("{\"unread\":1}");
    assertThat(get(SYMFONY, "/api/notifications/unread-count").asString())
        .isEqualTo("{\"unread\":1}");
    assertBothSeeTheSame("après insertion par un autre écrivain");

    Response bySymfony = call(SYMFONY, "POST", "/api/notifications/read-all");
    assertThat(bySymfony.asString()).isEqualTo("{\"unread\":0}");
    assertThat(get(NOTIFICATION, "/api/notifications/unread-count").asString())
        .isEqualTo("{\"unread\":0}");
    assertBothSeeTheSame("après read-all de Symfony");
  }
}
