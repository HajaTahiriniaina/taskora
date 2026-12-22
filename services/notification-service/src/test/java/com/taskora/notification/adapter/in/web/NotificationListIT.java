package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ContractSchema;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.NotificationWebTestBase;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-001 (critique), 006 (volet back), 007 — {@code GET /api/notifications} et {@code
 * /unread-count} sur MariaDB réelle : compteur et 40 plus récentes, isolation, ordre déterministe
 * (N-DV-8), représentation {@code Presenter::notification}, aucune lecture de la corbeille, aucun
 * cache (R-N5). Rouge tant que les routes ne sont pas servies (404 aujourd'hui).
 */
class NotificationListIT extends NotificationWebTestBase {
  private static final String LIST = "/api/notifications";
  private static final String COUNT = "/api/notifications/unread-count";

  @BeforeEach
  void world() {
    NotifData.world();
  }

  private static String minute(int i) {
    return String.format("2026-12-01 %02d:%02d:00", 8 + i / 60, i % 60);
  }

  /** 45 notifications de Bob (ids 90001 à 90045, de plus en plus récentes). */
  private void bobFortyFive(Set<Integer> unreadIds) {
    List<String> rows = new ArrayList<>();
    for (int i = 1; i <= 45; i++) {
      int id = NotifData.BASE + i;
      rows.add(
          NotifData.notificationSql(
              id,
              "card_comment",
              "Message de Bob " + id,
              !unreadIds.contains(id),
              minute(i),
              NotifData.BOB,
              NotifData.ALICE,
              NotifData.BOARD,
              NotifData.CARD));
    }
    for (int i = 1; i <= 10; i++) {
      int id = NotifData.BASE + 500 + i;
      rows.add(
          NotifData.notificationSql(
              id,
              "card_comment",
              "Message de Carla " + id,
              false,
              minute(100 + i),
              NotifData.CARLA,
              NotifData.ALICE,
              NotifData.BOARD,
              NotifData.CARD));
    }
    NotifData.exec(rows.toArray(String[]::new));
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 45 notifications de Bob dont 5 non lues, celles de Carla : unread=5, 40 items,"
          + " aucune de Carla, de la plus récente à la plus ancienne")
  void bobSeesHisFortyMostRecent() {
    // 3 non lues dans la fenêtre des 40 plus récentes, 2 en dehors : unread compte toutes les non
    // lues.
    bobFortyFive(
        Set.of(
            NotifData.BASE + 45,
            NotifData.BASE + 44,
            NotifData.BASE + 43,
            NotifData.BASE + 2,
            NotifData.BASE + 1));
    Response r = get(NotifData.BOB, LIST);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    JsonNode body = jsonOk(r);
    assertThat(body.get("unread").asInt()).isEqualTo(5);
    JsonNode items = body.get("items");
    assertThat(items.size()).isEqualTo(40);
    List<Integer> ids = new ArrayList<>();
    items.forEach(n -> ids.add(n.get("id").asInt()));
    assertThat(ids.getFirst()).isEqualTo(NotifData.BASE + 45);
    assertThat(ids.getLast()).isEqualTo(NotifData.BASE + 6);
    assertThat(ids).isSortedAccordingTo(java.util.Comparator.reverseOrder());
    items.forEach(n -> assertThat(n.get("message").asString()).startsWith("Message de Bob"));
    assertThat(items.get(0).get("read").asBoolean()).isFalse();
    assertThat(items.get(3).get("read").asBoolean()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 la réponse suit le schéma du contrat (additionalProperties: false) : liste,"
          + " éléments, types, énumération, 200 en application/json")
  void responseMatchesContractSchema() {
    bobFortyFive(Set.of(NotifData.BASE + 45));
    Response r = get(NotifData.BOB, LIST);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.getContentType()).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    assertThat(ContractSchema.violations("NotificationList", jsonOk(r))).isEmpty();
    Response count = get(NotifData.BOB, COUNT);
    assertThat(count.statusCode()).isEqualTo(200);
    assertThat(count.asString()).isEqualTo("{\"unread\":1}");
    assertThat(ContractSchema.violations("UnreadCount", jsonOk(count))).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-001 aucune notification : {unread:0, items:[]}, compteur 0")
  void emptyList() {
    Response r = get(NotifData.BOB, LIST);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(r.asString()).isEqualTo("{\"unread\":0,\"items\":[]}");
    assertThat(get(NotifData.BOB, COUNT).asString()).isEqualTo("{\"unread\":0}");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 exactement 40 notifications : toutes rendues ; 41 : la plus ancienne manque")
  void windowBoundaries() {
    List<String> rows = new ArrayList<>();
    for (int i = 1; i <= 41; i++) {
      rows.add(
          NotifData.notificationSql(
              NotifData.BASE + i,
              "card_due",
              "Echeance " + i,
              true,
              minute(i),
              NotifData.BOB,
              null,
              null,
              null));
    }
    NotifData.exec(rows.subList(0, 40).toArray(String[]::new));
    assertThat(jsonOk(get(NotifData.BOB, LIST)).get("items").size()).isEqualTo(40);
    NotifData.exec(rows.get(40));
    JsonNode items = jsonOk(get(NotifData.BOB, LIST)).get("items");
    assertThat(items.size()).isEqualTo(40);
    assertThat(items.get(0).get("id").asInt()).isEqualTo(NotifData.BASE + 41);
    assertThat(items.get(39).get("id").asInt()).isEqualTo(NotifData.BASE + 2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 ex aequo à la seconde : created_at DESC puis id DESC (N-DV-8), y compris à la"
          + " limite des 40")
  void ordersTiesById() {
    String same = "2026-12-01 12:00:00";
    List<String> rows = new ArrayList<>();
    // identifiants insérés dans le désordre, même seconde
    for (int i : new int[] {13, 11, 15, 12, 14, 10}) {
      rows.add(
          NotifData.notificationSql(
              NotifData.BASE + i,
              "card_moved",
              "Ex aequo " + i,
              false,
              same,
              NotifData.BOB,
              NotifData.ALICE,
              NotifData.BOARD,
              NotifData.CARD));
    }
    rows.add(
        NotifData.notificationSql(
            NotifData.BASE + 99,
            "card_moved",
            "Plus ancienne",
            false,
            "2026-12-01 11:59:59",
            NotifData.BOB,
            null,
            null,
            null));
    rows.add(
        NotifData.notificationSql(
            NotifData.BASE + 1,
            "card_moved",
            "Plus récente, id plus petit",
            false,
            "2026-12-01 12:00:01",
            NotifData.BOB,
            null,
            null,
            null));
    NotifData.exec(rows.toArray(String[]::new));
    List<Integer> ids = new ArrayList<>();
    jsonOk(get(NotifData.BOB, LIST)).get("items").forEach(n -> ids.add(n.get("id").asInt()));
    assertThat(ids)
        .containsExactly(
            NotifData.BASE + 1,
            NotifData.BASE + 15,
            NotifData.BASE + 14,
            NotifData.BASE + 13,
            NotifData.BASE + 12,
            NotifData.BASE + 11,
            NotifData.BASE + 10,
            NotifData.BASE + 99);

    // 42 ex aequo : la coupure à 40 garde les 40 identifiants les plus grands
    NotifData.exec("DELETE FROM taskora.notification WHERE recipient_id = " + NotifData.BOB);
    List<String> tie = new ArrayList<>();
    for (int i = 1; i <= 42; i++) {
      tie.add(
          NotifData.notificationSql(
              NotifData.BASE + i,
              "card_moved",
              "Egalité " + i,
              true,
              same,
              NotifData.BOB,
              null,
              null,
              null));
    }
    java.util.Collections.shuffle(tie, new java.util.Random(7));
    NotifData.exec(tie.toArray(String[]::new));
    JsonNode items = jsonOk(get(NotifData.BOB, LIST)).get("items");
    assertThat(items.size()).isEqualTo(40);
    assertThat(items.get(0).get("id").asInt()).isEqualTo(NotifData.BASE + 42);
    assertThat(items.get(39).get("id").asInt()).isEqualTo(NotifData.BASE + 3);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 représentation NotificationView : membres dans l'ordre, acteur, tableau, carte,"
          + " date ATOM de Paris")
  void representation() {
    NotifData.notification(
        NotifData.BASE + 1,
        "card_comment",
        "Alice a commenté « Carte 9601 » 🎉",
        false,
        "2026-12-01 17:00:00",
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.CARD);
    JsonNode item = jsonOk(get(NotifData.BOB, LIST)).get("items").get(0);
    List<String> names = new ArrayList<>();
    item.propertyNames().forEach(names::add);
    assertThat(names)
        .containsExactly(
            "id",
            "type",
            "message",
            "read",
            "actor",
            "boardId",
            "boardTitle",
            "cardId",
            "createdAt");
    assertThat(item.get("id").asInt()).isEqualTo(NotifData.BASE + 1);
    assertThat(item.get("type").asString()).isEqualTo("card_comment");
    assertThat(item.get("message").asString()).isEqualTo("Alice a commenté « Carte 9601 » 🎉");
    assertThat(item.get("read").asBoolean()).isFalse();
    JsonNode actor = item.get("actor");
    assertThat(actor.get("id").asInt()).isEqualTo(NotifData.ALICE);
    assertThat(actor.get("name").asString()).isEqualTo("Alice");
    assertThat(actor.get("email").asString()).isEqualTo(NotifData.email(NotifData.ALICE));
    assertThat(actor.get("avatarColor").asString()).isEqualTo("#6366f1");
    assertThat(item.get("boardId").asInt()).isEqualTo(NotifData.BOARD);
    assertThat(item.get("boardTitle").asString()).isEqualTo("Tableau Alpha");
    assertThat(item.get("cardId").asInt()).isEqualTo(NotifData.CARD);
    assertThat(item.get("createdAt").asString()).isEqualTo("2026-12-01T17:00:00+01:00");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "board_invite",
        "member_joined",
        "member_removed",
        "card_assigned",
        "card_moved",
        "card_due",
        "card_comment"
      })
  @DisplayName("SC-NOTIF-001 chacun des 7 types est rendu tel que stocké et conforme au schéma")
  void everyType(String type) {
    NotifData.notification(
        NotifData.BASE + 1,
        type,
        "Texte " + type,
        false,
        NotifData.STAMP,
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        null);
    JsonNode body = jsonOk(get(NotifData.BOB, LIST));
    assertThat(body.get("items").get(0).get("type").asString()).isEqualTo(type);
    assertThat(ContractSchema.violations("NotificationList", body)).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-001 acteur supprimé ou action anonyme : actor:null")
  void deletedOrAnonymousActor() {
    NotifData.user(9604, "Dan");
    NotifData.notification(
        NotifData.BASE + 1,
        "card_assigned",
        "Dan vous a assigné",
        false,
        "2026-12-01 10:00:01",
        NotifData.BOB,
        9604,
        NotifData.BOARD,
        NotifData.CARD);
    NotifData.notification(
        NotifData.BASE + 2,
        "card_due",
        "Action anonyme",
        false,
        "2026-12-01 10:00:00",
        NotifData.BOB,
        null,
        NotifData.BOARD,
        NotifData.CARD);
    assertThat(jsonOk(get(NotifData.BOB, LIST)).get("items").get(0).get("actor").isObject())
        .isTrue();
    NotifData.exec("DELETE FROM taskora.`user` WHERE id = 9604");
    JsonNode items = jsonOk(get(NotifData.BOB, LIST)).get("items");
    assertThat(items.size()).isEqualTo(2);
    assertThat(items.get(0).get("actor").isNull()).isTrue();
    assertThat(items.get(1).get("actor").isNull()).isTrue();
    assertThat(items.get(0).get("message").asString()).isEqualTo("Dan vous a assigné");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 sans tableau : boardId, boardTitle et cardId à null ; tableau ou carte dans la"
          + " corbeille : titre et identifiants visibles (la corbeille n'est jamais lue)")
  void boardlessAndTrashed() {
    NotifData.notification(
        NotifData.BASE + 1,
        "member_removed",
        "Retiré",
        false,
        "2026-12-01 10:00:03",
        NotifData.BOB,
        NotifData.ALICE,
        null,
        null);
    NotifData.notification(
        NotifData.BASE + 2,
        "card_moved",
        "Tableau dans la corbeille",
        false,
        "2026-12-01 10:00:02",
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.TRASHED_BOARD,
        NotifData.CARD_IN_TRASHED_BOARD);
    NotifData.notification(
        NotifData.BASE + 3,
        "card_moved",
        "Carte dans la corbeille",
        false,
        "2026-12-01 10:00:01",
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.TRASHED_CARD);
    JsonNode items = jsonOk(get(NotifData.BOB, LIST)).get("items");
    assertThat(items.size()).isEqualTo(3);
    JsonNode none = items.get(0);
    assertThat(none.get("boardId").isNull()).isTrue();
    assertThat(none.get("boardTitle").isNull()).isTrue();
    assertThat(none.get("cardId").isNull()).isTrue();
    JsonNode board = items.get(1);
    assertThat(board.get("boardId").asInt()).isEqualTo(NotifData.TRASHED_BOARD);
    assertThat(board.get("boardTitle").asString()).isEqualTo("Tableau Corbeille");
    assertThat(board.get("cardId").asInt()).isEqualTo(NotifData.CARD_IN_TRASHED_BOARD);
    JsonNode card = items.get(2);
    assertThat(card.get("boardTitle").asString()).isEqualTo("Tableau Alpha");
    assertThat(card.get("cardId").asInt()).isEqualTo(NotifData.TRASHED_CARD);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 dates : hiver +01:00, été +02:00, heure ambiguë d'octobre au décalage d'hiver"
          + " (+01:00), secondes entières")
  void dateOffsets() {
    String[][] stamps = {
      {"2026-12-01 17:00:00", "2026-12-01T17:00:00+01:00"},
      {"2026-07-01 12:30:45", "2026-07-01T12:30:45+02:00"},
      {"2026-10-25 02:30:00", "2026-10-25T02:30:00+01:00"},
      {"2026-10-25 01:59:59", "2026-10-25T01:59:59+02:00"},
      {"2026-10-25 03:00:00", "2026-10-25T03:00:00+01:00"}
    };
    for (int i = 0; i < stamps.length; i++) {
      NotifData.notification(
          NotifData.BASE + i + 1,
          "card_due",
          "Date " + i,
          true,
          stamps[i][0],
          NotifData.BOB,
          null,
          null,
          null);
    }
    JsonNode items = jsonOk(get(NotifData.BOB, LIST)).get("items");
    assertThat(items.size()).isEqualTo(stamps.length);
    for (JsonNode n : items) {
      int index = n.get("id").asInt() - NotifData.BASE - 1;
      assertThat(n.get("createdAt").asString()).as("date %d", index).isEqualTo(stamps[index][1]);
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-006 une notification insérée par un autre écrivain (SQL direct, comme Symfony) est"
          + " comptée au unread-count suivant ; le titre renommé du tableau est visible à la requête"
          + " suivante (aucun cache)")
  void noCacheBetweenWriters() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    assertThat(get(NotifData.BOB, COUNT).asString()).isEqualTo("{\"unread\":1}");
    NotifData.simple(NotifData.BASE + 2, NotifData.BOB, false, "2026-12-01 10:00:05");
    assertThat(get(NotifData.BOB, COUNT).asString()).isEqualTo("{\"unread\":2}");
    assertThat(jsonOk(get(NotifData.BOB, LIST)).get("items").get(0).get("boardTitle").asString())
        .isEqualTo("Tableau Alpha");
    NotifData.exec(
        "UPDATE taskora.board SET title = 'Tableau renommé' WHERE id = " + NotifData.BOARD);
    assertThat(jsonOk(get(NotifData.BOB, LIST)).get("items").get(0).get("boardTitle").asString())
        .isEqualTo("Tableau renommé");
    NotifData.exec(
        "UPDATE taskora.notification SET is_read = 1 WHERE recipient_id = " + NotifData.BOB);
    assertThat(get(NotifData.BOB, COUNT).asString()).isEqualTo("{\"unread\":0}");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-006 unread-count ne compte que les non lues du compte, jamais celles d'un autre")
  void unreadCountIsolation() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    NotifData.simple(NotifData.BASE + 2, NotifData.BOB, true, "2026-12-01 10:00:01");
    NotifData.simple(NotifData.BASE + 3, NotifData.CARLA, false, "2026-12-01 10:00:02");
    NotifData.simple(NotifData.BASE + 4, NotifData.CARLA, false, "2026-12-01 10:00:03");
    assertThat(get(NotifData.BOB, COUNT).asString()).isEqualTo("{\"unread\":1}");
    assertThat(get(NotifData.CARLA, COUNT).asString()).isEqualTo("{\"unread\":2}");
    assertThat(get(NotifData.ALICE, COUNT).asString()).isEqualTo("{\"unread\":0}");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-007 notification member_removed sans tableau : boardId null ; tableau purgé"
          + " (cascade, compte root) : sa notification n'existe plus")
  void purgedBoardNotificationDisappears() {
    NotifData.notification(
        NotifData.BASE + 1,
        "member_removed",
        "Vous avez été retiré",
        false,
        "2026-12-01 10:00:01",
        NotifData.BOB,
        NotifData.ALICE,
        null,
        null);
    NotifData.notification(
        NotifData.BASE + 2,
        "card_comment",
        "Sur un tableau qui sera purgé",
        false,
        "2026-12-01 10:00:00",
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.CARD);
    JsonNode before = jsonOk(get(NotifData.BOB, LIST));
    assertThat(before.get("unread").asInt()).isEqualTo(2);
    assertThat(before.get("items").get(0).get("boardId").isNull()).isTrue();
    NotifData.exec("DELETE FROM taskora.board WHERE id = " + NotifData.BOARD);
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM taskora.notification WHERE id = ?", NotifData.BASE + 2))
        .isZero();
    JsonNode after = jsonOk(get(NotifData.BOB, LIST));
    assertThat(after.get("unread").asInt()).isEqualTo(1);
    assertThat(after.get("items").size()).isEqualTo(1);
    assertThat(after.get("items").get(0).get("id").asInt()).isEqualTo(NotifData.BASE + 1);
    assertThat(get(NotifData.BOB, COUNT).asString()).isEqualTo("{\"unread\":1}");
  }

  @Test
  @DisplayName("SC-NOTIF-007 carte purgée (cascade) : sa notification n'existe plus")
  void purgedCardNotificationDisappears() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    NotifData.exec("DELETE FROM taskora.card WHERE id = " + NotifData.CARD);
    JsonNode after = jsonOk(get(NotifData.BOB, LIST));
    assertThat(after.get("unread").asInt()).isZero();
    assertThat(after.get("items").size()).isZero();
  }
}
