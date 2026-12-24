package com.taskora.imports.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.Id5Exports;
import com.taskora.imports.support.ImportDatabase;
import com.taskora.imports.support.ImportWebTestBase;
import java.net.http.HttpResponse;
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
 * SC-IMPORT-039, ID5 vu de l'utilisateur : 400 et jamais 500, board jamais appelé ; la limite
 * d'imbrication est contrôlée sur le {@code json_valid} de la MariaDB de test.
 */
class ImportId5IT extends ImportWebTestBase {
  private static long jsonValid(String json) {
    return ImportDatabase.count("SELECT JSON_VALID(?)", json);
  }

  private void assertRefused(Map<String, Object> export) {
    HttpResponse<String> r = importFile(Exports.bytes(export));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", Fixtures.NOT_AN_EXPORT)));
    assertThat(BOARD.connections()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : badges.comments = 999999999999 → 400, jamais 500")
  void commentCounterOutOfRange() {
    assertRefused(Id5Exports.withCommentCounter(999_999_999_999L));
  }

  static Stream<Arguments> tooDeep() {
    return Id5Exports.places().stream()
        .flatMap(
            place -> Stream.of(Id5Exports.MAX_NESTING + 1, 40).map(n -> Arguments.of(place, n)));
  }

  @ParameterizedTest(name = "{0}, {1} niveaux")
  @MethodSource("tooDeep")
  @DisplayName("SC-IMPORT-039 — ID5 : donnée d'activité trop imbriquée pour json_valid → 400")
  void activityDataTooDeep(String place, int levels) {
    assertRefused(Id5Exports.nested(place, levels));
  }

  @Test
  @DisplayName(
      "SC-IMPORT-039 — ID5 : limite réelle de json_valid, 31 niveaux valides et 32 invalides")
  void realLimitOfTheDatabase() {
    assertThat(jsonValid(data(Id5Exports.MAX_NESTING))).isOne();
    assertThat(jsonValid(data(Id5Exports.MAX_NESTING + 1))).isZero();
  }

  private static String data(int levels) {
    return JSON.writeValueAsString(Map.of("from", Id5Exports.arrays(levels), "to", "x"));
  }

  static List<String> places() {
    return Id5Exports.places();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("places")
  @DisplayName(
      "SC-IMPORT-039 — ID5 : juste sous la limite, 201 et donnée envoyée à board valide pour json_valid")
  void justUnderTheLimit(String place) {
    HttpResponse<String> r =
        importFile(Exports.bytes(Id5Exports.nested(place, Id5Exports.MAX_NESTING)));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    JsonNode sent = JSON.readTree(BOARD.requests().getFirst().text());
    JsonNode activity = sent.get("activities").get(0);
    assertThat(jsonValid(JSON.writeValueAsString(activity.get("data")))).isOne();
  }
}
