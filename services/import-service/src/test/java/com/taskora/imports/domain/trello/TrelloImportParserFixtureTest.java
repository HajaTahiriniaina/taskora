package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Fixtures.NOW;
import static com.taskora.imports.support.Fixtures.OWNER;
import static com.taskora.imports.support.Fixtures.PARIS;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.CommandProjection;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.PhpOracle;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-001, SC-IMPORT-018 (critique) — l'analyseur contre la projection de l'import complet
 * faite par le vrai {@code TrelloImporter} sur une base jetable : fixture de référence de
 * SC-IMPORT-001 (5 listes dont 1 fermée, 40 cartes dont 3 fermées, étiquettes, checklists, 12
 * commentaires, 2 membres rapprochables, liens internes, 6 fichiers dont 1 malveillant), cas
 * limites (titres longs, couleurs inconnues, dates, homonymes, liens) et numérotation de
 * SC-IMPORT-029. Comparaison champ à champ, section par section.
 */
class TrelloImportParserFixtureTest {
  private static final List<String> SECTIONS =
      List.of(
          "board",
          "members",
          "labels",
          "lists",
          "cards",
          "checklist",
          "comments",
          "activities",
          "files",
          "report");

  private static JsonNode oracle(String name) {
    return PhpOracle.results("t0-import.json").stream()
        .filter(r -> r.get("name").asString().equals(name))
        .findFirst()
        .orElseThrow()
        .get("result");
  }

  static Stream<Arguments> exports() {
    return Stream.of("reference", "numbering-248", "edge")
        .flatMap(n -> SECTIONS.stream().map(s -> Arguments.of(n, s)));
  }

  @ParameterizedTest(name = "{0} / {1}")
  @MethodSource("exports")
  @DisplayName("SC-IMPORT-018 commande appliquée = tableau écrit par PHP, champ à champ")
  void sameAsPhp(String export, String section) {
    TrelloExportParser.Parsed parsed =
        new TrelloExportParser(PARIS)
            .parse(PhpOracle.export(export), OWNER, Fixtures.knownUsers(), NOW);
    Map<String, Object> projection = CommandProjection.project(parsed);
    JsonNode expected = oracle(export);
    if ("members".equals(section)) {
      List<Object> ids = new java.util.ArrayList<>();
      expected.get("members").forEach(m -> ids.add(m.get("user_id").asLong()));
      assertThat(projection.get("members")).as(export + " members").isEqualTo(ids);
    } else if ("board".equals(section)) {
      Map<String, Object> board = new java.util.LinkedHashMap<>();
      for (String k : List.of("title", "description", "background", "card_seq", "owner_id")) {
        board.put(k, PhpOracle.java(expected.get("board").get(k)));
      }
      assertThat(projection.get("board")).as(export + " board").isEqualTo(board);
    } else {
      assertThat(projection.get(section))
          .as(export + " " + section)
          .isEqualTo(subset(section, expected.get(section)));
    }
  }

  /** Colonnes de la projection de l'oracle que la commande détermine. */
  private static Object subset(String section, JsonNode rows) {
    if ("report".equals(section)) {
      return PhpOracle.java(rows);
    }
    Map<String, List<String>> keys =
        Map.of(
            "labels", List.of("name", "color"),
            "lists", List.of("title", "position", "archived_at"),
            "cards",
                List.of(
                    "number",
                    "title",
                    "description",
                    "position",
                    "due_date",
                    "completed",
                    "archived_at",
                    "cover",
                    "created_at",
                    "list",
                    "labels",
                    "assignees"),
            "checklist", List.of("card", "content", "done", "position"),
            "comments", List.of("card", "author_id", "external_author", "content", "created_at"),
            "activities",
                List.of("card", "actor_id", "external_actor", "type", "data", "created_at"),
            "files",
                List.of(
                    "card",
                    "trello_id",
                    "url",
                    "name",
                    "bytes",
                    "date",
                    "uploader_id",
                    "cover",
                    "status"));
    java.util.ArrayList<Object> out = new java.util.ArrayList<>();
    for (JsonNode row : rows) {
      Map<String, Object> m = new java.util.LinkedHashMap<>();
      for (String k : keys.get(section)) {
        m.put(
            k,
            "data".equals(k) ? PhpOracle.javaEmptyAsMap(row.get(k)) : PhpOracle.java(row.get(k)));
      }
      out.add(m);
    }
    return out;
  }

  @Test
  @DisplayName(
      "SC-IMPORT-001 la fixture de référence : 5 listes, 39 cartes importées, 5 fichiers en attente")
  void referenceShape() {
    TrelloExportParser.Parsed parsed =
        new TrelloExportParser(PARIS)
            .parse(PhpOracle.export("reference"), OWNER, Fixtures.knownUsers(), NOW);
    TrelloImportCommand c = parsed.command();
    assertThat(c.version()).isEqualTo(1);
    assertThat(c.lists()).hasSize(5);
    assertThat(c.lists().stream().filter(l -> l.archivedAt() != null)).hasSize(1);
    assertThat(c.cards()).hasSize(39);
    assertThat(c.cards().stream().filter(k -> k.archivedAt() != null)).hasSize(3);
    assertThat(c.comments()).hasSize(12);
    assertThat(c.files()).hasSize(5);
    assertThat(parsed.report().filesMalicious()).isEqualTo(1);
    assertThat(parsed.report().membersMatched()).containsExactly("Élodie Durand", "Bob Lemoine");
    assertThat(c.memberIds()).containsExactly(2L, 4L);
  }

  @Test
  @DisplayName("SC-IMPORT-018 ID1 homonymes : le dernier (plus grand id) l'emporte, comme PHP")
  void homonymLastWins() {
    TrelloExportParser.Parsed parsed =
        new TrelloExportParser(PARIS)
            .parse(PhpOracle.export("reference"), OWNER, Fixtures.knownUsers(), NOW);
    assertThat(parsed.command().memberIds()).contains(4L).doesNotContain(3L);
  }

  @Test
  @DisplayName("SC-IMPORT-018 l'analyseur est pur : mêmes entrées, même commande")
  void deterministic() {
    TrelloExportParser parser = new TrelloExportParser(PARIS);
    var a = parser.parse(PhpOracle.export("edge"), OWNER, Fixtures.knownUsers(), NOW);
    var b = parser.parse(PhpOracle.export("edge"), OWNER, Fixtures.knownUsers(), NOW);
    assertThat(a).isEqualTo(b);
  }
}
