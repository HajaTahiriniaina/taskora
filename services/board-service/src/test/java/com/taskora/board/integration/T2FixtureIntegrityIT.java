package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.Fixture;
import com.taskora.board.support.T2ApiTestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Sql;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Socle de T2 : le jeu {@code fixtures/board-t2.sql} est sain (V2 à V8 à 0, V1 violé par la seule
 * grande liste, écart hérité voulu) et correspond aux constantes de {@link T2Fixture} et aux aides.
 * Aucun scénario de T2 ici : ce test garde la fixture, il ne teste pas board-service.
 */
class T2FixtureIntegrityIT extends T2ApiTestBase {

  @Test
  @DisplayName("socle T2 — verify : V2 à V8 à 0, V1 violé par la seule grande liste 2204")
  void invariants() {
    Map<String, Long> counters = verifyReport().counters();
    counters.forEach((name, value) -> {
      if (!name.equals("V1.open_card_positions")) {
        assertThat(value).as(name).isZero();
      }
    });
    assertThat(counters.get("V1.open_card_positions")).isEqualTo(1L);
    assertThat(T2Sql.v1ViolatingLists()).containsExactly(T2Fixture.LIST_BIG);
    assertInvariantsExceptBigList();
  }

  @Test
  @DisplayName(
      "socle T2 — grande liste : 75 cartes, 65 positions distinctes, 10 doublons, ordre (position, id)")
  void bigList() {
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_BIG))
        .containsExactlyElementsOf(T2Fixture.bigListOrder());
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_BIG)).hasSize(T2Fixture.BIG_CARD_COUNT);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(DISTINCT position) FROM taskora.card WHERE list_id = ?",
                T2Fixture.LIST_BIG))
        .isEqualTo(T2Fixture.BIG_CARD_COUNT - T2Fixture.BIG_DUPLICATED_POSITIONS);
    for (int k = 1; k <= T2Fixture.BIG_CARD_COUNT; k++) {
      int id = T2Fixture.BIG_FIRST_CARD - 1 + k;
      assertThat(T2Sql.cardPosition(id))
          .as("position de %d", id)
          .isEqualTo(T2Fixture.bigCardPosition(k));
      assertThat(T2Sql.cardNumber(id)).as("numéro de %d", id).isEqualTo(T2Fixture.bigCardNumber(k));
    }
  }

  @Test
  @DisplayName(
      "socle T2 — listes : positions des listes, ouvertes 0 à 3, archivée, corbeille, tableau B")
  void lists() {
    assertThat(T2Sql.listPositions(T2Fixture.BOARD))
        .containsEntry(T2Fixture.LIST_TODO, 0)
        .containsEntry(T2Fixture.LIST_FILTERS, 1)
        .containsEntry(T2Fixture.LIST_EMPTY, 2)
        .containsEntry(T2Fixture.LIST_BIG, 3)
        .containsEntry(T2Fixture.LIST_ARCHIVED, 4)
        .containsEntry(T2Fixture.LIST_TRASHED, 5)
        .containsEntry(T2Fixture.LIST_ARCHIVED_2, 6)
        .containsEntry(T2Fixture.LIST_TRASHED_2, 7);
    assertThat(T2Sql.openListIds(T2Fixture.BOARD)).containsExactlyElementsOf(T2Fixture.OPEN_LISTS);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.board_list WHERE archived_at IS NOT NULL AND board_id = ?",
                T2Fixture.BOARD))
        .isEqualTo(2);
    assertThat(
            BoardDatabase.count(
                "SELECT COUNT(*) FROM taskora.board_list WHERE deleted_at IS NOT NULL AND board_id = ?",
                T2Fixture.BOARD))
        .isEqualTo(2);
    assertThat(T2Sql.cardListId(T2Fixture.CARD_B_1)).isEqualTo(T2Fixture.LIST_B_OPEN);
    assertThat(T2Sql.cardListId(T2Fixture.CARD_B_IN_ARCHIVED_LIST))
        .isEqualTo(T2Fixture.LIST_B_ARCHIVED);
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.board_member WHERE board_id = ? AND user_id = ?",
                T2Fixture.BOARD_B,
                Fixture.ALICE))
        .as("Alice n'est pas membre du tableau B")
        .isZero();
  }

  @Test
  @DisplayName(
      "socle T2 — cartes : ouvertes, archivées (−1), corbeille (−1), liste dans la corbeille (positions conservées)")
  void cards() {
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_TODO))
        .containsExactlyElementsOf(T2Fixture.TODO_OPEN);
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_FILTERS))
        .containsExactlyElementsOf(T2Fixture.FILTER_CARDS);
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_EMPTY)).isEmpty();
    for (int id :
        List.of(
            T2Fixture.CARD_ARCHIVED_1,
            T2Fixture.CARD_ARCHIVED_2,
            T2Fixture.CARD_TRASHED,
            T2Fixture.CARD_ARCHIVED_AND_TRASHED,
            T2Fixture.CARD_ARCHIVED_IN_ARCHIVED_LIST,
            T2Fixture.CARD_TRASHED_BEFORE_LIST)) {
      assertThat(T2Sql.cardPosition(id)).as("position de %d", id).isEqualTo(-1);
    }
    assertThat(T2Sql.openCardIds(T2Fixture.LIST_TRASHED))
        .containsExactlyElementsOf(T2Fixture.TRASHED_LIST_CARDS);
    assertThat(T2Sql.openPositions(T2Fixture.LIST_TRASHED)).containsExactly(0, 1, 2);
    assertThat(T2Sql.cardNumber(T2Fixture.F_NUMBER_12)).isEqualTo(12);
    assertThat(
            scalar(
                "SELECT deleted_by_id FROM taskora.card WHERE id = ?",
                T2Fixture.CARD_TRASHED_BEFORE_LIST))
        .isNull();
  }

  @Test
  @DisplayName(
      "socle T2 — tableau importé : plus grand numéro 248, carte 3205 numérotée 249, card_seq 249")
  void importedBoard() {
    assertThat(T2Sql.cardSeq(T2Fixture.BOARD_IMPORTED)).isEqualTo(T2Fixture.BOARD_IMPORTED_SEQ);
    assertThat(T2Sql.cardNumber(T2Fixture.CARD_NO_ID_SHORT)).isEqualTo(249);
    assertThat(
            count(
                "SELECT MAX(number) FROM taskora.card WHERE board_id = ? AND id <> ?",
                T2Fixture.BOARD_IMPORTED,
                T2Fixture.CARD_NO_ID_SHORT))
        .isEqualTo(T2Fixture.IMPORTED_MAX_NUMBER_WITH_ID_SHORT);
    assertThat(T2Sql.cardSeq(T2Fixture.BOARD)).isEqualTo(T2Fixture.BOARD_SEQ);
    assertThat(count("SELECT MAX(number) FROM taskora.card WHERE board_id = ?", T2Fixture.BOARD))
        .isEqualTo(T2Fixture.BOARD_SEQ);
  }

  @Test
  @DisplayName(
      "socle T2 — échéances : valeurs murales UTC écrites comme Symfony, catégories relatives à NOW")
  void dueDates() {
    assertThat(scalar("SELECT due_date FROM taskora.card WHERE id = ?", T2Fixture.F_DUE_WINTER))
        .isEqualTo("2026-12-01T16:00");
    assertThat(
            query("SELECT due_date FROM taskora.card WHERE id = ?", T2Fixture.F_DUE_SUMMER)
                .getFirst()
                .get("due_date"))
        .isEqualTo(LocalDateTime.of(2026, 7, 1, 15, 0, 0));
    Instant now = Fixture.NOW;
    assertThat(buckets(T2Fixture.F_DUE_OVERDUE, now)).containsExactly("overdue");
    assertThat(buckets(T2Fixture.F_DUE_PAST_DONE, now)).isEmpty();
    assertThat(buckets(T2Fixture.F_DUE_IN_2H, now)).containsExactly("day", "week", "month");
    assertThat(buckets(T2Fixture.F_DUE_IN_3D, now)).containsExactly("week", "month");
    assertThat(buckets(T2Fixture.F_DUE_IN_20D, now)).containsExactly("month");
    assertThat(buckets(T2Fixture.F_DUE_BEYOND, now)).isEmpty();
    assertThat(buckets(T2Fixture.F_DUE_EDGE_NOW, now)).containsExactly("day", "week", "month");
    assertThat(buckets(T2Fixture.F_DUE_EDGE_PLUS_1D, now)).containsExactly("week", "month");
    assertThat(buckets(T2Fixture.F_DUE_EDGE_PLUS_7D, now)).containsExactly("month");
    assertThat(buckets(T2Fixture.F_DUE_EDGE_PLUS_30D, now)).isEmpty();
    assertThat(buckets(T2Fixture.F_DUE_MINUS_1S, now)).containsExactly("overdue");
    assertThat(buckets(T2Fixture.F_DUE_WINTER, now)).containsExactly("week", "month");
    assertThat(buckets(T2Fixture.F_DUE_SUMMER, now)).containsExactly("overdue");
    assertThat(buckets(T2Fixture.F_ACME_BLOCKING, now)).containsExactly("day", "week", "month");
    assertThat(buckets(T2Fixture.F_NUMBER_12, now)).containsExactly("none");
  }

  @Test
  @DisplayName("socle T2 — échéance relative recalculée : setDueRelative suit l'horloge fournie")
  void relativeDue() {
    Instant other = Instant.parse("2027-03-01T08:00:00Z");
    T2Fixture.setDueRelative(T2Fixture.F_DUE_OVERDUE, other, Duration.ofHours(-1));
    assertThat(buckets(T2Fixture.F_DUE_OVERDUE, other)).containsExactly("overdue");
    T2Fixture.setDueRelative(T2Fixture.F_DUE_OVERDUE, other, Duration.ofHours(2));
    assertThat(buckets(T2Fixture.F_DUE_OVERDUE, other)).containsExactly("day", "week", "month");
  }

  @Test
  @DisplayName(
      "socle T2 — pièces jointes : couverture avec miniature, sans miniature, non image, commentaire, autre carte")
  void attachments() {
    Map<String, Object> cover =
        query("SELECT * FROM taskora.attachment WHERE id = ?", T2Fixture.ATT_IMAGE_WITH_THUMB)
            .getFirst();
    assertThat(cover.get("thumb_key")).isEqualTo(T2Fixture.ATT_IMAGE_THUMB_KEY);
    assertThat(cover.get("storage_key")).isEqualTo(T2Fixture.ATT_IMAGE_STORAGE_KEY);
    assertThat(
            scalar(
                "SELECT cover_attachment_id FROM taskora.card WHERE id = ?", T2Fixture.CARD_DETAIL))
        .isEqualTo(String.valueOf(T2Fixture.ATT_IMAGE_WITH_THUMB));
    assertThat(
            scalar(
                "SELECT thumb_key FROM taskora.attachment WHERE id = ?",
                T2Fixture.ATT_IMAGE_NO_THUMB))
        .isNull();
    assertThat(
            scalar(
                "SELECT mime_type FROM taskora.attachment WHERE id = ?", T2Fixture.ATT_NOT_IMAGE))
        .isEqualTo("application/pdf");
    assertThat(
            scalar(
                "SELECT comment_id FROM taskora.attachment WHERE id = ?",
                T2Fixture.ATT_COMMENT_FILE))
        .isEqualTo(String.valueOf(T2Fixture.COMMENT_1));
    assertThat(
            scalar(
                "SELECT card_id FROM taskora.attachment WHERE id = ?",
                T2Fixture.ATT_OTHER_CARD_IMAGE))
        .isEqualTo(String.valueOf(T2Fixture.CARD_B));
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.attachment WHERE card_id = ?", T2Fixture.CARD_DETAIL))
        .isEqualTo(4);
  }

  @Test
  @DisplayName(
      "socle T2 — commentaires, checklist, étiquettes, assignés, valeurs de champs (encodage PHP)")
  void cardContent() {
    assertThat(
            count("SELECT COUNT(*) FROM taskora.comment WHERE card_id = ?", T2Fixture.CARD_DETAIL))
        .isEqualTo(3);
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.checklist_item WHERE card_id = ?",
                T2Fixture.CARD_DETAIL))
        .isEqualTo(4);
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.checklist_item WHERE card_id = ? AND done = 1",
                T2Fixture.CARD_DETAIL))
        .isEqualTo(2);
    assertThat(count("SELECT COUNT(*) FROM taskora.label WHERE board_id = ?", T2Fixture.BOARD))
        .isEqualTo(3);
    assertThat(count("SELECT COUNT(*) FROM taskora.label WHERE board_id = ?", T2Fixture.BOARD_B))
        .isEqualTo(1);
    assertThat(
            scalar(
                "SELECT value FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?",
                T2Fixture.F_ACCENT_OPTION,
                T2Fixture.FIELD_CLIENT))
        .as("encodage PHP : \\u00e9 échappé")
        .isEqualTo("\"opt_\\u00e9\"");
    assertThat(
            scalar(
                "SELECT value FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?",
                T2Fixture.F_ACME_BLOCKING,
                T2Fixture.FIELD_BLOCKING))
        .isEqualTo("true");
    assertThat(
            scalar(
                "SELECT value FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?",
                T2Fixture.F_NUMBER_12,
                T2Fixture.FIELD_ESTIMATE))
        .isEqualTo("8");
    assertThat(
            scalar(
                "SELECT GROUP_CONCAT(user_id) FROM taskora.card_assignee WHERE card_id = ?",
                T2Fixture.F_FIELD_VALUE))
        .isEqualTo("3,4");
  }

  @Test
  @DisplayName(
      "socle T2 — historique : acteur externe, acteur supprimé, même seconde, 75 entrées en groupes de 3")
  void activities() {
    assertThat(T2Sql.activityIds(T2Fixture.CARD_DETAIL))
        .containsExactlyElementsOf(T2Fixture.DETAIL_ACTIVITY_ORDER);
    assertThat(T2Sql.activityTypes(T2Fixture.CARD_DETAIL))
        .contains(
            "created",
            "renamed",
            "member_added",
            "cover_set",
            "attachment",
            "checklist_done",
            "moved",
            "completed",
            "priority",
            "label_added");
    Map<String, Object> external =
        query("SELECT * FROM taskora.activity WHERE id = ?", T2Fixture.ACTIVITY_EXTERNAL)
            .getFirst();
    assertThat(external.get("external_actor")).isEqualTo("Trello");
    assertThat(external.get("actor_id")).isNull();
    Map<String, Object> deleted =
        query("SELECT * FROM taskora.activity WHERE id = ?", T2Fixture.ACTIVITY_DELETED_ACTOR)
            .getFirst();
    assertThat(deleted.get("external_actor")).isNull();
    assertThat(deleted.get("actor_id")).isNull();
    assertThat(T2Sql.activityData(T2Fixture.ACTIVITY_EMPTY_DATA)).isEqualTo("[]");
    assertThat(
            count(
                "SELECT COUNT(DISTINCT created_at) FROM taskora.activity WHERE id IN (7005, 7006, 7007, 7011, 7012)"))
        .isEqualTo(1);
    assertThat(T2Sql.activityData(7004))
        .isEqualTo("{\"image\":\"\\/uploads\\/t2\\/photo-couverture.png\"}");
    assertThat(T2Sql.activityCount(T2Fixture.CARD_HISTORY_75))
        .isEqualTo(T2Fixture.HISTORY_75_COUNT);
    assertThat(
            count(
                "SELECT COUNT(*) FROM (SELECT created_at FROM taskora.activity WHERE card_id = ?"
                    + " GROUP BY created_at HAVING COUNT(*) > 1) g",
                T2Fixture.CARD_HISTORY_75))
        .isPositive();
  }

  @Test
  @DisplayName("socle T2 — aides : requête encodée, corps, chemins")
  void helpers() {
    assertThat(T2Requests.query(T2Requests.params("q", "50% a_b é", "cf[1]", "acme,globex")))
        .isEqualTo("?q=50%25%20a_b%20%C3%A9&cf%5B1%5D=acme%2Cglobex");
    assertThat(T2Requests.query(Map.of())).isEmpty();
    assertThat(T2Requests.body("listId", 2202, "position", 0))
        .isEqualTo("{\"listId\":2202,\"position\":0}");
    assertThat(T2Requests.Paths.moveCard(3001)).isEqualTo("/api/cards/3001/move");
    assertThat(T2Requests.Paths.restoreTrashedList(2206))
        .isEqualTo("/api/trash/lists/2206/restore");
    assertThat(T2Fixture.dueBuckets(null, false, Fixture.NOW)).isEqualTo(Set.of("none"));
  }

  private static Set<String> buckets(int cardId, Instant now) {
    Map<String, Object> row =
        query("SELECT due_date, completed FROM taskora.card WHERE id = ?", cardId).getFirst();
    return T2Fixture.dueBuckets(
        (LocalDateTime) row.get("due_date"), ((Number) row.get("completed")).intValue() != 0, now);
  }
}
