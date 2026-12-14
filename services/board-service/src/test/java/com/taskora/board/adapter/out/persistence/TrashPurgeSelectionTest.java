package com.taskora.board.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.application.port.out.ExpiredTrashQueryPort;
import com.taskora.board.application.port.out.TrashClockPort;
import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.T5ApiTestBase;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-TRASH-008 — seuil et sélection de la purge planifiée égalent Symfony ({@code
 * t5-threshold.json}, généré par le vrai PHP : 20 horloges, heures ambiguë et inexistante, 29
 * février, fin d'année). Pour chaque horloge : le seuil {@code TrashClockPort#purgeBound()} égale
 * le seuil PHP ; les cartes, listes et tableaux dont {@code deleted_at} est strictement avant le
 * seuil sont les seuls sélectionnés.
 */
class TrashPurgeSelectionTest extends T5ApiTestBase {
  private static final DateTimeFormatter DB = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  static Stream<JsonNode> thresholds() throws IOException {
    try (InputStream in =
        TrashPurgeSelectionTest.class.getResourceAsStream("/php-oracle/t5-threshold.json")) {
      List<JsonNode> out = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).get("thresholds").forEach(out::add);
      return out.stream();
    }
  }

  private static String name(JsonNode t) {
    return t.get("id").asText() + " " + t.get("comment").asText();
  }

  @ParameterizedTest(name = "{index}")
  @MethodSource("thresholds")
  @DisplayName("SC-TRASH-008 — le seuil de board-service égale celui de Symfony (20 horloges)")
  void boundEqualsPhp(JsonNode t) {
    CLOCK.set(OffsetDateTime.parse(t.get("now").asText()).toInstant());
    LocalDateTime bound = bean(TrashClockPort.class).purgeBound();
    assertThat(bound.format(DB)).as(name(t)).isEqualTo(t.get("bound").asText());
  }

  @ParameterizedTest(name = "{index}")
  @MethodSource("thresholds")
  @DisplayName(
      "SC-TRASH-008 — les cartes, listes et tableaux sélectionnés sont exactement ceux que Symfony purge (strictement avant le seuil)")
  void selectionEqualsPhp(JsonNode t) {
    LocalDateTime bound = LocalDateTime.parse(t.get("bound").asText(), DB);
    List<Integer> expected = new ArrayList<>();
    int n = 0;
    for (JsonNode c : t.get("candidates")) {
      int id = 53000 + n++;
      String when = c.get("deletedAt").asText();
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.board (id, title, description, background, created_at, owner_id,"
              + " card_seq, show_card_numbers, deleted_at, deleted_by_id)"
              + " VALUES (?, 'sel', NULL, 'ocean', '2026-01-01 00:00:00', 1, 1, 1, ?, 1)",
          id,
          when);
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
              + " deleted_at, deleted_by_id) VALUES (?, 'sel', 0, NULL, 52101, NULL, ?, 1)",
          id,
          when);
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.card (id, title, description, position, due_date, completed, cover,"
              + " priority, created_at, list_id, created_by_id, number, board_id,"
              + " cover_attachment_id, archived_at, deleted_at, deleted_by_id) VALUES (?, 'sel',"
              + " NULL, ?, NULL, 0, NULL, 'none', '2026-01-01 00:00:00', 52201, 1, ?, 52101, NULL,"
              + " NULL, ?, 1)",
          id,
          100 + n,
          100 + n,
          when);
      if (c.get("purged").asBoolean()) {
        expected.add(id);
      }
    }
    ExpiredTrashQueryPort query = bean(ExpiredTrashQueryPort.class);
    assertThat(only(query.expiredBoards(bound, 0, 1000)))
        .as(name(t) + " boards")
        .isEqualTo(expected);
    assertThat(only(query.expiredLists(bound, 0, 1000))).as(name(t) + " lists").isEqualTo(expected);
    assertThat(only(query.expiredCards(bound, 0, 1000))).as(name(t) + " cards").isEqualTo(expected);
  }

  private static List<Integer> only(List<Integer> ids) {
    return ids.stream().filter(i -> i >= 53000).sorted().toList();
  }

  @org.junit.jupiter.api.Test
  @DisplayName(
      "SC-TRASH-008 — la sélection se fait par lots de 100 au plus, par id croissant, à partir du dernier id vu")
  void batchesAreOrderedAndResumable() {
    for (int i = 0; i < 5; i++) {
      BoardDatabase.rootExecute(
          "INSERT INTO taskora.board_list (id, title, position, color, board_id, archived_at,"
              + " deleted_at, deleted_by_id)"
              + " VALUES (?, 'lot', 0, NULL, 52101, NULL, '2000-01-01 00:00:00', 1)",
          54000 + i);
    }
    ExpiredTrashQueryPort query = bean(ExpiredTrashQueryPort.class);
    LocalDateTime bound = LocalDateTime.parse("2026-01-01 00:00:00", DB);
    List<Integer> first = query.expiredLists(bound, 54000 - 1, 2);
    assertThat(first).containsExactly(54000, 54001);
    assertThat(query.expiredLists(bound, 54001, 2)).containsExactly(54002, 54003);
    assertThat(query.expiredLists(bound, 54003, 2)).containsExactly(54004);
    assertThat(query.expiredLists(bound, 54004, 2)).isEmpty();
  }

  @org.junit.jupiter.api.Test
  @DisplayName("SC-TRASH-008 — les éléments vivants (deleted_at NULL) ne sont jamais sélectionnés")
  void liveItemsNeverSelected() {
    LocalDateTime far = LocalDateTime.parse("2100-01-01 00:00:00", DB);
    ExpiredTrashQueryPort query = bean(ExpiredTrashQueryPort.class);
    assertThat(query.expiredCards(far, 0, 1000)).doesNotContain(52302);
    assertThat(query.expiredBoards(far, 0, 1000)).doesNotContain(52101, 52102);
    assertThat(query.expiredLists(far, 0, 1000)).doesNotContain(52201, 52203);
  }
}
