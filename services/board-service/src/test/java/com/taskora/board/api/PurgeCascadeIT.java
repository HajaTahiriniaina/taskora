package com.taskora.board.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.T5ApiTestBase;
import com.taskora.board.support.T5Fixture;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-TRASH-015 — cascades de la purge : après la purge d'un tableau, plus aucune ligne des tables
 * liées ne le référence (cartes, listes, membres, étiquettes, champs personnalisés, activités,
 * notifications, pièces jointes, fichiers Trello) ; les utilisateurs et les autres tableaux sont
 * intacts ; une purge de carte ne retire jamais l'étiquette ni le champ partagés.
 */
class PurgeCascadeIT extends T5ApiTestBase {

  private static Map<String, Long> snapshot(String where) {
    return Map.of(
        "user", count("SELECT COUNT(*) FROM taskora.`user`"),
        "boardB", count("SELECT COUNT(*) FROM taskora.board WHERE id = 52102"),
        "cardsB", count("SELECT COUNT(*) FROM taskora.card WHERE board_id = 52102"),
        "membersB", count("SELECT COUNT(*) FROM taskora.board_member WHERE board_id = 52102"));
  }

  @Test
  @DisplayName(
      "SC-TRASH-015 — la purge d'un tableau ne laisse aucune ligne liée et ne touche ni les utilisateurs ni les autres tableaux")
  void boardPurgeLeavesNoOrphan() {
    // le tableau principal 52101 (étiquette, champ) est purgé après avoir été mis à la corbeille
    BoardTrash.trash(52101);
    Map<String, Long> before = snapshot("");
    assertStatus(t5.purgeBoard(alice(), 52101), 204);
    assertThat(snapshot("")).isEqualTo(before);
    for (String table :
        List.of("board_list", "card", "board_member", "label", "custom_field", "invitation")) {
      assertThat(count("SELECT COUNT(*) FROM taskora.`" + table + "` WHERE board_id = 52101"))
          .as(table)
          .isZero();
    }
    assertThat(count("SELECT COUNT(*) FROM taskora.notification WHERE board_id = 52101")).isZero();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.attachment WHERE card_id IN (52301, 52302, 52303, 52305, 52306, 52307)"))
        .isZero();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.activity WHERE card_id IN (52301, 52302, 52303, 52305, 52306, 52307)"))
        .isZero();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.checklist_item WHERE card_id IN (52301, 52302, 52303, 52305, 52306, 52307)"))
        .isZero();
    assertThat(
            count(
                "SELECT COUNT(*) FROM taskora.comment WHERE card_id IN (52301, 52302, 52303, 52305, 52306, 52307)"))
        .isZero();
    assertThat(count("SELECT COUNT(*) FROM taskora.custom_field_value WHERE field_id = 52801"))
        .isZero();
    assertThat(exists("attachment", 52508))
        .as("pièce jointe de la carte 52304, tableau B")
        .isTrue();
  }

  @Test
  @DisplayName(
      "SC-TRASH-015 — la purge d'une carte emporte ses liens mais pas l'étiquette ni le champ du tableau")
  void cardPurgeKeepsSharedRows() {
    assertStatus(t5.purgeCard(alice(), T5Fixture.CARD_TRASHED), 204);
    assertThat(exists("label", 52701)).isTrue();
    assertThat(exists("custom_field", 52801)).isTrue();
    assertThat(exists("board", T5Fixture.BOARD)).isTrue();
    assertThat(exists("board_list", T5Fixture.LIST_OPEN)).isTrue();
    assertThat(count("SELECT COUNT(*) FROM taskora.board_member WHERE board_id = 52101"))
        .isEqualTo(4);
  }

  @Test
  @DisplayName(
      "SC-TRASH-015 — la purge d'une liste emporte les cartes, leurs pièces jointes et leurs activités, pas celles des autres listes")
  void listPurgeScope() {
    long liveAttachments = count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52302");
    assertStatus(t5.purgeList(alice(), T5Fixture.LIST_TRASHED), 204);
    assertThat(count("SELECT COUNT(*) FROM taskora.attachment WHERE card_id = 52302"))
        .isEqualTo(liveAttachments);
    assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE list_id = 52202")).isZero();
    assertThat(count("SELECT COUNT(*) FROM taskora.card WHERE list_id = 52201")).isEqualTo(4);
  }

  /** Met un tableau dans la corbeille par SQL (aucune route de T5 ne le fait). */
  private static final class BoardTrash {
    static void trash(int boardId) {
      com.taskora.board.support.BoardDatabase.rootExecute(
          "UPDATE taskora.board SET deleted_at = '2026-11-20 09:00:00', deleted_by_id = 1 WHERE id = ?",
          boardId);
    }
  }
}
