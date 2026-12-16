package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.NotificationWebTestBase;
import io.restassured.response.Response;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-NOTIF-022 (EN1 à EN4 corrigés) et IDOR de SC-NOTIF-004 : la notification d'un autre, une
 * notification inexistante et un identifiant non canonique donnent le <b>même</b> 404 (statut,
 * corps, {@code Content-Type}, {@code Cache-Control}), aucune 500, la ligne d'un autre inchangée.
 * Rouge tant que les routes ne sont pas servies.
 */
class NotificationAccessMatrixIT extends NotificationWebTestBase {
  private static final int BOB_BOARD_INVITE = NotifData.BASE + 1;
  private static final int BOB_TRASHED_CARD = NotifData.BASE + 2;
  private static final int BOB_WITH_CARD = NotifData.BASE + 3;
  private static final int CARLA_WITH_CARD = NotifData.BASE + 10;
  private static final int CARLA_WITHOUT_CARD = NotifData.BASE + 11;
  private static final int CARLA_OTHER_BOARD = NotifData.BASE + 12;
  private static final int MISSING = NotifData.BASE + 999;

  @BeforeEach
  void world() {
    NotifData.world();
    NotifData.notification(
        BOB_BOARD_INVITE,
        "board_invite",
        "Invitation de Bob",
        false,
        NotifData.STAMP,
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        null);
    NotifData.notification(
        BOB_TRASHED_CARD,
        "card_moved",
        "Carte de Bob dans la corbeille",
        false,
        NotifData.STAMP,
        NotifData.BOB,
        NotifData.ALICE,
        NotifData.BOARD,
        NotifData.TRASHED_CARD);
    NotifData.simple(BOB_WITH_CARD, NotifData.BOB, false, NotifData.STAMP);
    NotifData.simple(CARLA_WITH_CARD, NotifData.CARLA, false, NotifData.STAMP);
    NotifData.notification(
        CARLA_WITHOUT_CARD,
        "member_removed",
        "Carla retirée",
        false,
        NotifData.STAMP,
        NotifData.CARLA,
        NotifData.ALICE,
        null,
        null);
    NotifData.notification(
        CARLA_OTHER_BOARD,
        "card_moved",
        "Carla, autre tableau",
        false,
        NotifData.STAMP,
        NotifData.CARLA,
        NotifData.ALICE,
        NotifData.TRASHED_BOARD,
        NotifData.CARD_IN_TRASHED_BOARD);
  }

  private static String read(Object id) {
    return "/api/notifications/" + id + "/read";
  }

  private static String one(Object id) {
    return "/api/notifications/" + id;
  }

  private static String signature(Response r) {
    return r.statusCode()
        + "|"
        + r.asString()
        + "|"
        + r.getHeader("Content-Type")
        + "|"
        + r.getHeader("Cache-Control");
  }

  private static void assertIsTheUniformNotFound(Response r, String what) {
    assertThat(r.statusCode()).as("%s : statut", what).isEqualTo(404);
    assertThat(r.asString()).as("%s : corps", what).isEqualTo(NOT_FOUND);
    assertThat(r.getHeader("Content-Type"))
        .as("%s : Content-Type", what)
        .isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control"))
        .as("%s : Cache-Control", what)
        .isEqualTo("no-cache, private");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 Bob marque puis supprime chacune des siennes (sans carte, carte dans la"
          + " corbeille, avec carte) : 200 puis 204")
  void bobHandlesHisOwn() {
    for (int id : new int[] {BOB_BOARD_INVITE, BOB_TRASHED_CARD, BOB_WITH_CARD}) {
      Response read = post(NotifData.BOB, read(id));
      assertThat(read.statusCode()).as("marquer %d : %s", id, read.asString()).isEqualTo(200);
      assertThat(json(read).get("read").asBoolean()).isTrue();
      Response del = delete(NotifData.BOB, one(id));
      assertThat(del.statusCode()).as("supprimer %d", id).isEqualTo(204);
    }
    assertThat(NotifData.rows(NotifData.BOB)).isZero();
    assertThat(NotifData.rows(NotifData.CARLA)).isEqualTo(3);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "90010",
        "90011",
        "90012",
        "90999",
        "abc",
        "0",
        "-1",
        "06",
        "%206",
        "2147483648",
        "99999999999",
        "12345678901234567890",
        "1.5",
        "1e3",
        "0x10",
        "%2B6",
        "read-all",
        "unread-count",
        "%E0%A5%A7"
      })
  @DisplayName(
      "SC-NOTIF-022 (EN2, EN4) celle de Carla, inexistante ou à l'identifiant non canonique : même 404"
          + " « Ressource introuvable. » pour marquer et pour supprimer, la ligne de Carla inchangée")
  void sameNotFound(String id) {
    long carlaRows = NotifData.rows(NotifData.CARLA);
    long carlaUnread = NotifData.unread(NotifData.CARLA);
    Response read = post(NotifData.BOB, read(id));
    Response del = delete(NotifData.BOB, one(id));
    assertIsTheUniformNotFound(read, "POST " + read(id));
    assertIsTheUniformNotFound(del, "DELETE " + one(id));
    assertThat(NotifData.rows(NotifData.CARLA)).isEqualTo(carlaRows);
    assertThat(NotifData.unread(NotifData.CARLA)).isEqualTo(carlaUnread);
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(3);
    assertThat(NotifData.unread(NotifData.BOB)).isEqualTo(3);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 les réponses pour une notification de Carla (avec ou sans carte, autre tableau),"
          + " un id inexistant et « abc » sont octet pour octet identiques (statut, corps, en-têtes)")
  void responsesAreIndistinguishable() {
    Set<String> signatures = new LinkedHashSet<>();
    for (Object id :
        List.of(CARLA_WITH_CARD, CARLA_WITHOUT_CARD, CARLA_OTHER_BOARD, MISSING, "abc")) {
      signatures.add(signature(post(NotifData.BOB, read(id))));
      signatures.add(signature(delete(NotifData.BOB, one(id))));
    }
    assertThat(signatures).hasSize(1);
    assertThat(signatures.iterator().next())
        .isEqualTo("404|" + NOT_FOUND + "|application/json|no-cache, private");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 les lignes de Carla (lecture et suppression tentées par Bob) restent exactement"
          + " ce qu'elles étaient")
  void carlaRowsUntouched() {
    List<Map<String, Object>> before =
        NotificationDatabase.query(
            "SELECT * FROM taskora.notification WHERE recipient_id = ? ORDER BY id",
            NotifData.CARLA);
    for (int id : new int[] {CARLA_WITH_CARD, CARLA_WITHOUT_CARD, CARLA_OTHER_BOARD}) {
      assertIsTheUniformNotFound(post(NotifData.BOB, read(id)), "POST " + id);
      assertIsTheUniformNotFound(delete(NotifData.BOB, one(id)), "DELETE " + id);
    }
    assertThat(
            NotificationDatabase.query(
                "SELECT * FROM taskora.notification WHERE recipient_id = ? ORDER BY id",
                NotifData.CARLA))
        .isEqualTo(before);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 IDOR dans l'autre sens : Carla n'atteint ni ne supprime la notification de Bob")
  void carlaCannotReachBob() {
    for (int id : new int[] {BOB_BOARD_INVITE, BOB_TRASHED_CARD, BOB_WITH_CARD}) {
      assertIsTheUniformNotFound(post(NotifData.CARLA, read(id)), "Carla POST " + id);
      assertIsTheUniformNotFound(delete(NotifData.CARLA, one(id)), "Carla DELETE " + id);
    }
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(3);
    assertThat(NotifData.unread(NotifData.BOB)).isEqualTo(3);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 aucune 5xx sur toute la matrice : statuts observés dans {200, 204, 404}")
  void neverFiveHundred() {
    Set<Integer> statuses = new LinkedHashSet<>();
    for (Object id :
        List.of(
            BOB_BOARD_INVITE,
            CARLA_WITH_CARD,
            MISSING,
            "abc",
            "0",
            "-1",
            "06",
            "%206",
            2147483647,
            "99999999999")) {
      statuses.add(post(NotifData.BOB, read(id)).statusCode());
      statuses.add(delete(NotifData.BOB, one(id)).statusCode());
    }
    assertThat(statuses).containsExactlyInAnyOrder(200, 204, 404);
  }
}
