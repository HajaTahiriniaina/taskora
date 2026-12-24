package com.taskora.imports.api;

import static com.taskora.imports.support.ActivitySizeExports.LIMIT;
import static com.taskora.imports.support.ActivitySizeExports.nameFor;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.ActivitySizeExports;
import com.taskora.imports.support.Exports;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.ImportWebTestBase;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-039, ID5 vu de l'utilisateur : donnée d'activité de plus de 4 Mio → 400, board jamais
 * appelé ; à la limite, 201 et exactement 4 Mio sur le fil.
 */
class ImportActivitySizeIT extends ImportWebTestBase {
  private void assertRefused(Map<String, Object> export) {
    byte[] file = Exports.bytes(export);
    assertThat(file.length).isLessThan(20 * Exports.MIB);
    HttpResponse<String> r = importFile(file);
    assertThat(BOARD.connections()).as("board jamais appelé").isZero();
    assertThat(r.statusCode()).as(r.body()).isEqualTo(400);
    assertThat(json(r)).isEqualTo(JSON.valueToTree(Map.of("error", Fixtures.NOT_AN_EXPORT)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : nom de 9 M de « é » repris 3 fois (mesure) → 400")
  void measuredName() {
    assertRefused(ActivitySizeExports.measured(3));
  }

  static Stream<Arguments> units() {
    return Stream.of(
        Arguments.of("ASCII", "a"),
        Arguments.of("é", "é"),
        Arguments.of("hors BMP", "😀"),
        Arguments.of("guillemet", "\""),
        Arguments.of("caractère de contrôle", "\u0001"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("units")
  @DisplayName("SC-IMPORT-039 — ID5 : donnée d'activité de 4 Mio + 1 octet → 400")
  void oneByteOver(String label, String unit) {
    assertRefused(ActivitySizeExports.member(nameFor(unit, LIMIT + 1)));
  }

  @Test
  @DisplayName("SC-IMPORT-039 — ID5 : plusieurs champs qui dépassent ensemble → 400")
  void severalFieldsTogether() {
    String half = "é".repeat(5 * Exports.MIB / 4);
    assertRefused(ActivitySizeExports.renamed(half, half));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("units")
  @DisplayName("SC-IMPORT-039 — ID5 : à 4 Mio exactement, 201 et 4 Mio envoyés à board")
  void exactLimit(String label, String unit) {
    HttpResponse<String> r =
        importFile(Exports.bytes(ActivitySizeExports.member(nameFor(unit, LIMIT))));
    assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
    assertThat(sentData(BOARD.requests().getFirst().text())).isEqualTo(LIMIT);
  }

  /** Octets de la seule donnée d'activité, tels que board les a reçus. */
  private static int sentData(String command) {
    int start = command.indexOf("\"data\":") + "\"data\":".length();
    int end = command.indexOf(",\"createdAt\":\"", start);
    return command.substring(start, end).getBytes(StandardCharsets.UTF_8).length;
  }
}
