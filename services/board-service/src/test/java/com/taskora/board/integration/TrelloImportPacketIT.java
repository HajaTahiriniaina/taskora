package com.taskora.board.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.ImportApiTestBase;
import com.taskora.board.support.ImportCommands;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-IMPORT-050 (décision du 23/12/2026) — toute valeur qu'import-service admet (4 Mio d'UTF-8 par
 * description, commentaire ou donnée d'activité) s'écrit avec le {@code max_allowed_packet} par
 * défaut, seule ou en lot. La donnée d'activité est stockée sous la forme PHP ({@code \\uXXXX},
 * {@code \/}), jusqu'à trois fois plus grosse que reçue ; le pilote échappe encore les barres
 * inverses sur le fil.
 */
class TrelloImportPacketIT extends ImportApiTestBase {
  private static final int MIB = 1024 * 1024;
  private static final int LIMIT = 4 * MIB;
  private static final JsonMapper WIRE = JsonMapper.builder().build();

  /** Texte d'au plus {@code bytes} octets d'UTF-8, complété à la taille exacte. */
  private static String raw(String unit, int bytes) {
    int cost = unit.getBytes(StandardCharsets.UTF_8).length;
    return unit.repeat(bytes / cost) + "a".repeat(bytes % cost);
  }

  /** Nom dont la donnée {@code {"name":…}}, sérialisée comme à l'envoi, pèse {@code bytes}. */
  private static String name(String unit, int bytes) {
    int cost = WIRE.writeValueAsBytes(unit).length - 2;
    int text = bytes - WIRE.writeValueAsBytes(Map.of("name", "")).length;
    String name = unit.repeat(text / cost) + "a".repeat(text % cost);
    assertThat(WIRE.writeValueAsBytes(Map.of("name", name))).hasSize(bytes);
    return name;
  }

  private static Map<String, Object> activity(String name) {
    return ImportCommands.obj(
        "card",
        0,
        "userId",
        2,
        "type",
        "member_added",
        "data",
        ImportCommands.obj("name", name),
        "createdAt",
        "2025-01-01 08:00:00",
        "externalActor",
        null);
  }

  private static Map<String, Object> comment(String content) {
    return ImportCommands.obj(
        "card",
        0,
        "authorId",
        2,
        "externalAuthor",
        null,
        "content",
        content,
        "createdAt",
        "2025-04-01 09:00:00");
  }

  @SuppressWarnings("unchecked")
  private static List<Object> part(Map<String, Object> command, String name) {
    return (List<Object>) command.get(name);
  }

  private static Map<String, Object> command() {
    Map<String, Object> command = ImportCommands.small();
    part(command, "activities").clear();
    part(command, "comments").clear();
    return command;
  }

  private static List<Long> lengths(String sql, int board) {
    return query(sql, board).stream().map(r -> ((Number) r.get("n")).longValue()).toList();
  }

  private static List<Long> activityLengths(int board) {
    return lengths(
        "SELECT LENGTH(a.data) AS n FROM taskora.activity a JOIN taskora.card c ON c.id = a.card_id"
            + " WHERE c.board_id = ? ORDER BY a.id",
        board);
  }

  private static List<Long> commentLengths(int board) {
    return lengths(
        "SELECT LENGTH(m.content) AS n FROM taskora.comment m JOIN taskora.card c ON c.id ="
            + " m.card_id WHERE c.board_id = ? ORDER BY m.id",
        board);
  }

  private static List<Long> descriptionLengths(int board) {
    return lengths(
        "SELECT COALESCE(LENGTH(description), 0) AS n FROM taskora.card WHERE board_id = ? ORDER BY number",
        board);
  }

  @Test
  @DisplayName("SC-IMPORT-050 — max_allowed_packet de la MariaDB de test : la valeur par défaut")
  void defaultPacket() {
    assertThat(count("SELECT @@global.max_allowed_packet")).isEqualTo(16 * MIB);
  }

  /** Unités : octets stockés par octet reçu jusqu'à 3, échappement SQL jusqu'à 2. */
  static Stream<Arguments> texts() {
    return Stream.of(
        Arguments.of("é", "é"),
        Arguments.of("hors BMP", "😀"),
        Arguments.of("apostrophe", "'"),
        Arguments.of("barre inverse", "\\"),
        Arguments.of("octet nul", "\0"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("texts")
  @DisplayName("SC-IMPORT-050 — description et commentaire de 4 Mio écrits tels quels")
  void descriptionAndComment(String label, String unit) {
    Map<String, Object> command = command();
    String value = raw(unit, LIMIT);
    part(command, "cards").set(1, ImportCommands.card(2, 1, value));
    part(command, "comments").add(comment(value));

    int board = created(apply(command));

    assertThat(descriptionLengths(board).get(1)).isEqualTo(LIMIT);
    assertThat(commentLengths(board)).containsExactly((long) LIMIT);
  }

  /** Unité, puis octets stockés par unité et octets reçus par unité. */
  static Stream<Arguments> activities() {
    return Stream.of(
        Arguments.of("é, pire cas : × 3", "é", 6, 2),
        Arguments.of("hors BMP : × 3", "😀", 12, 4),
        Arguments.of("€ : × 2", "€", 6, 3),
        Arguments.of("barre oblique : × 2", "/", 2, 1),
        Arguments.of("barre inverse", "\\", 2, 2),
        Arguments.of("guillemet", "\"", 2, 2),
        Arguments.of("caractère de contrôle", "\u0001", 6, 6),
        Arguments.of("ASCII", "a", 1, 1));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("activities")
  @DisplayName("SC-IMPORT-050 — donnée d'activité de 4 Mio reçue, écrite sous la forme PHP")
  void activityAtTheLimit(String label, String unit, int stored, int received) {
    Map<String, Object> command = command();
    part(command, "activities").add(activity(name(unit, LIMIT)));

    int board = created(apply(command));

    // {"name":"…"} : 11 octets autour du texte ; reste complété de « a ».
    long units = (LIMIT - 11) / received;
    long rest = (LIMIT - 11) % received;
    assertThat(activityLengths(board)).containsExactly(11 + units * stored + rest);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-050 — lots de plusieurs valeurs proches de 4 Mio, puis de petites : tout est écrit")
  void batchOfLargeValues() {
    Map<String, Object> command = command();
    String text = raw("é", LIMIT);
    List<Object> activities = part(command, "activities");
    activities.add(activity("petit"));
    for (int i = 0; i < 3; i++) {
      part(command, "cards").add(ImportCommands.card(3 + i, 2 + i, raw("\\", LIMIT)));
      part(command, "comments").add(comment(text));
      activities.add(activity(name("é", LIMIT)));
    }
    command.put("cardSeq", 5);
    // Puis des valeurs moyennes, groupées à plusieurs par lot.
    for (int i = 0; i < 40; i++) {
      activities.add(activity(name("é", 100 * 1024)));
      part(command, "comments").add(comment(raw("'", 200 * 1024)));
    }

    int board = created(apply(command));

    assertThat(activityLengths(board)).hasSize(44);
    assertThat(commentLengths(board)).hasSize(43);
    assertThat(descriptionLengths(board)).hasSize(5);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-050 — descriptions de 4 Mio à lien interne, réécrites après l'insertion (UPDATE groupé)")
  void rewrittenDescriptions() {
    Map<String, Object> command = command();
    String link = "voir https://trello.com/c/AaAa1111 ";
    String description = link + raw("é", LIMIT - link.length());
    for (int i = 0; i < 2; i++) {
      part(command, "cards").add(ImportCommands.card(3 + i, 2 + i, description));
    }
    command.put("cardSeq", 4);

    int board = created(apply(command));

    assertThat(descriptionLengths(board).subList(2, 4))
        .allSatisfy(n -> assertThat(n).isBetween(LIMIT - 64L, (long) LIMIT));
  }
}
