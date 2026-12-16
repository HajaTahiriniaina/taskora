package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ContractSchema;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.NotificationWebTestBase;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-004 (marquer lue, supprimer ; EN1 à EN3 corrigés) et SC-NOTIF-005 (tout marquer lu) sur
 * MariaDB réelle. Rouge tant que les routes ne sont pas servies.
 */
class NotificationMarkingIT extends NotificationWebTestBase {
  private static final int OWN = NotifData.BASE + 1;

  @BeforeEach
  void world() {
    NotifData.world();
  }

  private static String read(int id) {
    return "/api/notifications/" + id + "/read";
  }

  private static String one(int id) {
    return "/api/notifications/" + id;
  }

  private static Map<String, Object> row(int id) {
    return NotificationDatabase.query("SELECT * FROM taskora.notification WHERE id = ?", id)
        .getFirst();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-004 la sienne avec carte : 200 read:true, deux fois (idempotent), conforme au schéma"
          + " du contrat, seule is_read change en base")
  void markOwnWithCard() {
    NotifData.simple(OWN, NotifData.BOB, false, "2026-12-01 10:00:00");
    Map<String, Object> before = row(OWN);
    for (int attempt = 1; attempt <= 2; attempt++) {
      Response r = post(NotifData.BOB, read(OWN));
      assertThat(r.statusCode()).as("essai %d : %s", attempt, r.asString()).isEqualTo(200);
      assertThat(r.getContentType()).isEqualTo("application/json");
      JsonNode body = json(r);
      assertThat(body.get("id").asInt()).isEqualTo(OWN);
      assertThat(body.get("read").asBoolean()).isTrue();
      assertThat(body.get("message").asString()).isEqualTo("Message " + OWN);
      assertThat(body.get("boardTitle").asString()).isEqualTo("Tableau Alpha");
      assertThat(body.get("actor").get("name").asString()).isEqualTo("Alice");
      assertThat(ContractSchema.violations("Notification", body)).isEmpty();
    }
    Map<String, Object> after = row(OWN);
    assertThat(((Number) after.get("is_read")).intValue()).isEqualTo(1);
    before.remove("is_read");
    after.remove("is_read");
    assertThat(after).isEqualTo(before);
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"board_invite", "member_joined", "member_removed"})
  @DisplayName(
      "SC-NOTIF-004 (EN1) notification sans carte : 200 read:true puis 204 à la suppression, jamais"
          + " 500")
  void markAndDeleteWithoutCard(String type) {
    boolean withBoard = "board_invite".equals(type);
    NotifData.notification(
        OWN,
        type,
        "Sans carte " + type,
        false,
        NotifData.STAMP,
        NotifData.BOB,
        NotifData.ALICE,
        withBoard ? NotifData.BOARD : null,
        null);
    Response read = post(NotifData.BOB, read(OWN));
    assertThat(read.statusCode()).as(read.asString()).isEqualTo(200);
    JsonNode body = json(read);
    assertThat(body.get("read").asBoolean()).isTrue();
    assertThat(body.get("type").asString()).isEqualTo(type);
    assertThat(body.get("cardId").isNull()).isTrue();
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
    Response del = delete(NotifData.BOB, one(OWN));
    assertThat(del.statusCode()).isEqualTo(204);
    assertThat(del.asString()).isEmpty();
    assertThat(NotifData.rows(NotifData.BOB)).isZero();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-004 (EN3) carte ou tableau dans la corbeille : la sienne se marque (200) et se"
          + " supprime (204), la corbeille n'est jamais lue")
  void trashedCardOrBoard() {
    NotifData.notification(
        OWN,
        "card_moved",
        "Carte dans la corbeille",
        false,
        NotifData.STAMP,
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.TRASHED_CARD);
    NotifData.notification(
        OWN + 1,
        "card_moved",
        "Tableau dans la corbeille",
        false,
        NotifData.STAMP,
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.TRASHED_BOARD,
        NotifData.CARD_IN_TRASHED_BOARD);
    for (int id : new int[] {OWN, OWN + 1}) {
      Response r = post(NotifData.BOB, read(id));
      assertThat(r.statusCode()).as("id %d : %s", id, r.asString()).isEqualTo(200);
      assertThat(json(r).get("read").asBoolean()).isTrue();
      assertThat(delete(NotifData.BOB, one(id)).statusCode()).isEqualTo(204);
    }
    assertThat(NotifData.rows(NotifData.BOB)).isZero();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-004 déjà lue : 200 read:true, le compteur ne bouge pas ; les autres restent non lues")
  void alreadyReadAndOthersUntouched() {
    NotifData.simple(OWN, NotifData.BOB, true, "2026-12-01 10:00:00");
    NotifData.simple(OWN + 1, NotifData.BOB, false, "2026-12-01 10:00:01");
    assertThat(post(NotifData.BOB, read(OWN)).statusCode()).isEqualTo(200);
    assertThat(NotifData.unread(NotifData.BOB)).isEqualTo(1);
    assertThat(post(NotifData.BOB, read(OWN + 1)).statusCode()).isEqualTo(200);
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(2);
  }

  @ParameterizedTest(name = "corps « {0} »")
  @ValueSource(strings = {"{\"read\":false}", "{pas du json", "[1,2]", "x"})
  @DisplayName("SC-NOTIF-004 le corps de la requête est ignoré, même invalide")
  void bodyIsIgnored(String body) {
    NotifData.simple(OWN, NotifData.BOB, false, "2026-12-01 10:00:00");
    Response r = as(NotifData.BOB).contentType("application/json").body(body).post(read(OWN));
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    assertThat(json(r).get("read").asBoolean()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-004 la suppression retire seulement la ligne visée ; supprimer deux fois puis marquer"
          + " une ligne supprimée : 404 « Ressource introuvable. »")
  void deleteThenMarkIsNotFound() {
    NotifData.simple(OWN, NotifData.BOB, false, "2026-12-01 10:00:00");
    NotifData.simple(OWN + 1, NotifData.BOB, false, "2026-12-01 10:00:01");
    assertThat(delete(NotifData.BOB, one(OWN)).statusCode()).isEqualTo(204);
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(1);
    Response again = delete(NotifData.BOB, one(OWN));
    assertThat(again.statusCode()).isEqualTo(404);
    assertThat(again.asString()).isEqualTo(NOT_FOUND);
    Response marked = post(NotifData.BOB, read(OWN));
    assertThat(marked.statusCode()).isEqualTo(404);
    assertThat(marked.asString()).isEqualTo(NOT_FOUND);
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-004 identifiant maximal 2147483647 (forme et borne admises) : 200 puis 204")
  void maximumIdentifier() {
    try {
      NotifData.simple(Integer.MAX_VALUE, NotifData.BOB, false, "2026-12-01 10:00:00");
      Response r = post(NotifData.BOB, read(Integer.MAX_VALUE));
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
      assertThat(json(r).get("id").asInt()).isEqualTo(Integer.MAX_VALUE);
      assertThat(delete(NotifData.BOB, one(Integer.MAX_VALUE)).statusCode()).isEqualTo(204);
    } finally {
      // Le compteur AUTO_INCREMENT resterait à la borne et ferait échouer les INSERT sans id
      // des autres IT (conteneur partagé) : on supprime la ligne puis on recale le compteur.
      NotifData.exec(
          "DELETE FROM taskora.notification WHERE id = " + Integer.MAX_VALUE,
          "ALTER TABLE taskora.notification AUTO_INCREMENT = 1");
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-005 12 non lues de Bob et 3 de Carla : {unread:0}, celles de Carla intactes, aucune"
          + " ligne supprimée")
  void markAllIsolatesCarla() {
    NotifData.exec(
        NotifData.simpleRows(NotifData.BASE + 100, 12, NotifData.BOB, 12, "2026-12-01 10:00:00")
            .toArray(String[]::new));
    NotifData.exec(
        NotifData.simpleRows(NotifData.BASE + 200, 3, NotifData.CARLA, 3, "2026-12-01 10:00:00")
            .toArray(String[]::new));
    Response r = post(NotifData.BOB, "/api/notifications/read-all");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    assertThat(r.getContentType()).isEqualTo("application/json");
    assertThat(r.asString()).isEqualTo("{\"unread\":0}");
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(12);
    assertThat(NotifData.unread(NotifData.CARLA)).isEqualTo(3);
    assertThat(NotifData.rows(NotifData.CARLA)).isEqualTo(3);
  }

  @Test
  @DisplayName("SC-NOTIF-005 sans aucune notification : 200 {unread:0}")
  void markAllWithoutNotifications() {
    Response r = post(NotifData.BOB, "/api/notifications/read-all");
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.asString()).isEqualTo("{\"unread\":0}");
  }

  @ParameterizedTest(name = "corps « {0} »")
  @ValueSource(strings = {"{\"unread\":5}", "{pas du json", "[1,2]", "null", "x"})
  @DisplayName("SC-NOTIF-005 le corps est ignoré (objet quelconque, JSON invalide, tableau) : 200")
  void markAllIgnoresBody(String body) {
    NotifData.simple(OWN, NotifData.BOB, false, "2026-12-01 10:00:00");
    Response r =
        as(NotifData.BOB)
            .contentType("application/json")
            .body(body)
            .post("/api/notifications/read-all");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    assertThat(r.asString()).isEqualTo("{\"unread\":0}");
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
  }

  @Test
  @DisplayName("SC-NOTIF-005 les lues le restent ; lues et non lues sont toutes à is_read = 1")
  void markAllKeepsReadOnes() {
    NotifData.simple(OWN, NotifData.BOB, true, "2026-12-01 10:00:00");
    NotifData.simple(OWN + 1, NotifData.BOB, false, "2026-12-01 10:00:01");
    assertThat(post(NotifData.BOB, "/api/notifications/read-all").statusCode()).isEqualTo(200);
    List<Map<String, Object>> rows =
        NotificationDatabase.query(
            "SELECT is_read FROM taskora.notification WHERE recipient_id = ?", NotifData.BOB);
    assertThat(rows).hasSize(2);
    rows.forEach(r -> assertThat(((Number) r.get("is_read")).intValue()).isEqualTo(1));
  }
}
