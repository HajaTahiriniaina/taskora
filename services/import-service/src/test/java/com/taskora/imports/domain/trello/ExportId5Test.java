package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Exports.CARD_ID;
import static com.taskora.imports.support.Exports.action;
import static com.taskora.imports.support.Exports.array;
import static com.taskora.imports.support.Exports.card;
import static com.taskora.imports.support.Exports.obj;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.model.KnownUser;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.Id5Exports;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-IMPORT-039, ID5 : compteur hors {@code INT} et donnée d'activité trop imbriquée pour {@code
 * json_valid} (décision du 23/12/2026) : refus de l'analyseur, jamais une autre exception.
 */
class ExportId5Test {
  private static TrelloExportParser.Parsed parse(Map<String, Object> export) {
    return new TrelloExportParser(Fixtures.PARIS)
        .parse(
            export,
            Fixtures.OWNER,
            List.of(new KnownUser(Fixtures.OWNER, "Alice Martin")),
            Fixtures.NOW);
  }

  private static void refused(Map<String, Object> export) {
    assertThatThrownBy(() -> parse(export))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }

  @ParameterizedTest(name = "badges.comments = {0}")
  @ValueSource(longs = {999_999_999_999L, 2_147_483_648L, -999_999_999_999L})
  @DisplayName("SC-IMPORT-039 — ID5 : badges.comments hors INT → refus")
  void commentCounterOutOfRange(long comments) {
    refused(Id5Exports.withCommentCounter(comments));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : somme des badges.comments hors INT → refus")
  void commentCounterSumOutOfRange() {
    Map<String, Object> export = Id5Exports.withCommentCounter(Integer.MAX_VALUE);
    Map<String, Object> other = card("5f00000000000000000000aa", 2);
    other.put("badges", obj("comments", 1));
    array(export, "cards").add(other);
    refused(export);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : badges.comments = 2147483647 accepté")
  void commentCounterAtTheBound() {
    assertThat(parse(Id5Exports.withCommentCounter(Integer.MAX_VALUE)).report().commentsInTrello())
        .isEqualTo(Integer.MAX_VALUE);
  }

  static Stream<Arguments> nestedPlaces() {
    return Id5Exports.places().stream().map(Arguments::of);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("nestedPlaces")
  @DisplayName("SC-IMPORT-039 — ID5 : donnée d'activité de profondeur 32 → refus")
  void activityDataTooDeep(String place) {
    refused(Id5Exports.nested(place, Id5Exports.MAX_NESTING + 1));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("nestedPlaces")
  @DisplayName("SC-IMPORT-039 — ID5 : donnée d'activité de profondeur 31 acceptée")
  void activityDataAtTheBound(String place) {
    assertThat(parse(Id5Exports.nested(place, Id5Exports.MAX_NESTING)).command().activities())
        .hasSize(1);
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : profondeur 32 faite d'objets → refus")
  void nestedObjectsTooDeep() {
    Object value = "x";
    for (int i = 0; i <= Id5Exports.MAX_NESTING; i++) {
      value = obj("a", value);
    }
    Map<String, Object> export = Exports.oneCard();
    array(export, "actions").add(action("updateCard", obj("old", obj("name", value))));
    refused(export);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — ID5 : une imbrication profonde qui ne produit aucune activité reste ignorée")
  void deepIgnoredFieldAccepted() {
    Map<String, Object> export = Exports.export("x");
    Map<String, Object> source = card(CARD_ID, 1);
    source.put("inconnu", Id5Exports.arrays(100));
    array(export, "cards").add(source);
    assertThat(parse(export).command().cards()).hasSize(1);
  }
}
