package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationWebTestBase;
import com.taskora.notification.support.SqlInstrumentation;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-023 (volet nombre de requêtes) et N-ADR-2 point 2 / N-ADR-11 point 3 : {@code
 * unread-count} = 1 requête sur {@code notification}, la liste = 2 (aucun N+1), 404 d'un autre et
 * 404 d'un inexistant = mêmes requêtes, jamais de lecture de la corbeille ni de {@code
 * board_member}. Mesuré côté serveur, à l'exécution JDBC ({@link SqlInstrumentation}). Rouge tant
 * que les routes ne sont pas servies.
 */
class NotificationQueryCountIT extends NotificationWebTestBase {
  @BeforeEach
  void world() {
    NotifData.world();
  }

  private static String normalized(String sql) {
    return sql.toLowerCase(Locale.ROOT).replace("`", "").replaceAll("\\s+", " ").trim();
  }

  private static List<String> notificationSql() {
    return SqlInstrumentation.notificationStatements().stream()
        .map(NotificationQueryCountIT::normalized)
        .toList();
  }

  /** Tout ce qui est exécuté, hors lecture du compte courant dans {@code user}. */
  private static void assertNothingBeyond(int notificationStatements) {
    List<String> all =
        SqlInstrumentation.statements().stream().map(NotificationQueryCountIT::normalized).toList();
    assertThat(all).hasSizeLessThanOrEqualTo(notificationStatements + 1);
    for (String sql : all) {
      assertThat(sql)
          .doesNotContain("board_member")
          .doesNotContain("deleted_at")
          .doesNotContain("push_subscription")
          .doesNotContain("internal_event_receipt");
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-023 unread-count : une seule requête sur notification (index recipient_id, is_read)")
  void unreadCountIsOneQuery() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    Response r = get(NotifData.BOB, "/api/notifications/unread-count");
    assertThat(r.asString()).isEqualTo("{\"unread\":1}");
    List<String> sql = notificationSql();
    assertThat(sql).hasSize(1);
    assertThat(sql.getFirst())
        .contains("count(*)")
        .contains("recipient_id = ?")
        .contains("is_read = 0");
    assertNothingBeyond(1);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-023 liste : deux requêtes sur notification (la liste jointe et le compteur), aucun N+1")
  void listIsTwoQueries() {
    List<String> rows =
        new ArrayList<>(
            NotifData.simpleRows(
                NotifData.BASE + 100, 40, NotifData.BOB, 10, "2026-12-01 10:00:00"));
    NotifData.exec(rows.toArray(String[]::new));
    SqlInstrumentation.reset();
    Response r = get(NotifData.BOB, "/api/notifications");
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(jsonOk(r).get("items").size()).isEqualTo(40);
    List<String> sql = notificationSql();
    assertThat(sql).hasSize(2);
    assertThat(sql)
        .anySatisfy(s ->
            assertThat(s)
                .contains("order by n.created_at desc, n.id desc")
                .containsPattern("limit (40|\\?)")
                .contains("left join board")
                .contains("left join user")
                .contains("recipient_id = ?"))
        .anySatisfy(s -> assertThat(s).contains("count(*)").contains("is_read = 0"));
    assertNothingBeyond(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-023 500 non lues pour un compte : compteur et liste corrects, mêmes nombres de requêtes")
  void fiveHundredUnread() {
    List<String> rows = new ArrayList<>();
    for (int i = 0; i < 500; i++) {
      rows.add(
          NotifData.notificationSql(
              NotifData.BASE + 1000 + i,
              "card_comment",
              "Non lue " + i,
              false,
              String.format("2026-12-01 %02d:%02d:00", 8 + i / 60, i % 60),
              NotifData.BOB,
              NotifData.ALICE,
              NotifData.BOARD,
              NotifData.CARD));
    }
    NotifData.exec(rows.toArray(String[]::new));
    SqlInstrumentation.reset();
    assertThat(get(NotifData.BOB, "/api/notifications/unread-count").asString())
        .isEqualTo("{\"unread\":500}");
    assertThat(notificationSql()).hasSize(1);
    SqlInstrumentation.reset();
    JsonNode body = jsonOk(get(NotifData.BOB, "/api/notifications"));
    assertThat(body.get("unread").asInt()).isEqualTo(500);
    assertThat(body.get("items").size()).isEqualTo(40);
    assertThat(notificationSql()).hasSize(2);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-023 (IDOR) 404 d'une notification d'un autre et 404 d'une inexistante : exactement"
          + " les mêmes requêtes, pour marquer comme pour supprimer")
  void otherAndMissingCostTheSame() {
    NotifData.simple(NotifData.BASE + 1, NotifData.CARLA, false, "2026-12-01 10:00:00");
    for (String method : List.of("POST", "DELETE")) {
      String suffix = "POST".equals(method) ? "/read" : "";
      SqlInstrumentation.reset();
      Response other =
          as(NotifData.BOB).request(method, "/api/notifications/" + (NotifData.BASE + 1) + suffix);
      List<String> otherSql = SqlInstrumentation.statements();
      SqlInstrumentation.reset();
      Response missing =
          as(NotifData.BOB).request(method, "/api/notifications/" + (NotifData.BASE + 2) + suffix);
      List<String> missingSql = SqlInstrumentation.statements();
      assertThat(other.statusCode()).as(method).isEqualTo(404);
      assertThat(missing.statusCode()).as(method).isEqualTo(404);
      assertThat(otherSql).as(method + " : requêtes").isEqualTo(missingSql);
      assertThat(otherSql.stream().filter(s -> normalized(s).contains("notification")).count())
          .as(method)
          .isPositive();
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 (EN4) identifiant non canonique : 404 sans aucune requête sur notification")
  void nonCanonicalIdentifierRunsNoNotificationQuery() {
    for (String id : List.of("abc", "0", "-1", "06", "%206", "2147483648", "99999999999")) {
      SqlInstrumentation.reset();
      Response read = post(NotifData.BOB, "/api/notifications/" + id + "/read");
      Response del = delete(NotifData.BOB, "/api/notifications/" + id);
      assertThat(read.statusCode()).as(id).isEqualTo(404);
      assertThat(read.asString()).as(id).isEqualTo(NOT_FOUND);
      assertThat(del.statusCode()).as(id).isEqualTo(404);
      assertThat(del.asString()).as(id).isEqualTo(NOT_FOUND);
      assertThat(SqlInstrumentation.notificationStatements()).as(id).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-004 requêtes exactes de N-ADR-11 point 3 : marquage = lecture restreinte au"
          + " destinataire puis UPDATE ... WHERE id = ? AND recipient_id = ?")
  void markReadQueries() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    assertThat(
            post(NotifData.BOB, "/api/notifications/" + (NotifData.BASE + 1) + "/read")
                .statusCode())
        .isEqualTo(200);
    List<String> sql = notificationSql();
    assertThat(sql).hasSize(2);
    assertThat(sql.getFirst()).startsWith("select").contains("recipient_id = ?");
    assertThat(sql.get(1))
        .isEqualTo("update notification set is_read = 1 where id = ? and recipient_id = ?");
    assertNothingBeyond(2);
  }

  @Test
  @DisplayName("SC-NOTIF-004 suppression = un seul DELETE ... WHERE id = ? AND recipient_id = ?")
  void deleteQuery() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    assertThat(delete(NotifData.BOB, "/api/notifications/" + (NotifData.BASE + 1)).statusCode())
        .isEqualTo(204);
    assertThat(notificationSql())
        .containsExactly("delete from notification where id = ? and recipient_id = ?");
    assertNothingBeyond(1);
  }

  @Test
  @DisplayName("SC-NOTIF-005 tout marquer lu = un seul UPDATE ... WHERE recipient_id = ?")
  void markAllQuery() {
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
    SqlInstrumentation.reset();
    assertThat(post(NotifData.BOB, "/api/notifications/read-all").statusCode()).isEqualTo(200);
    assertThat(notificationSql())
        .containsExactly("update notification set is_read = 1 where recipient_id = ?");
    assertNothingBeyond(1);
  }
}
