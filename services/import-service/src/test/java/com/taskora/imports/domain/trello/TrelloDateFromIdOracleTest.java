package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Fixtures.NOW;
import static com.taskora.imports.support.Fixtures.PARIS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.PhpOracle;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-018 (IF9, I-ADR-3 point 2) — dates en heure murale telle que Symfony l'enregistre :
 * {@code dateFromId} (fuseau de Paris), dates ISO avec {@code Z} ou décalage (chiffres du texte,
 * sans conversion), sans décalage (Paris, heure inexistante de mars décalée), « maintenant ».
 */
class TrelloDateFromIdOracleTest {
  private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  private static String nowWall() {
    return LocalDateTime.ofInstant(NOW, PARIS).format(WALL);
  }

  static Stream<Arguments> dateFromId() {
    return PhpOracle.results("t0-date-from-id.json").stream()
        .map(
            r -> {
              JsonNode result = r.get("result");
              String wall = result.get("wall").asString();
              return Arguments.of(r.get("input").asString(), "<now>".equals(wall) ? nowWall() : wall);
            });
  }

  @ParameterizedTest(name = "« {0} »")
  @MethodSource("dateFromId")
  @DisplayName("SC-IMPORT-018 dateFromId() rend l'heure murale de Paris que rend PHP")
  void dateFromIdSameAsPhp(String id, String expected) {
    assertThat(TrelloDates.dateFromId(id, PARIS, NOW)).isEqualTo(expected);
  }

  /** Numéros de carte de l'export « edge » dans la projection de l'oracle. */
  static Stream<Arguments> dueDates() {
    return Stream.of(
        Arguments.of("2026-03-01T10:00:00.000Z", 300),
        Arguments.of("2026-03-01T10:00:00+02:00", 302),
        Arguments.of("2026-03-01T10:00:00", 303),
        Arguments.of("2026-03-01", 304),
        Arguments.of("2026-03-29T02:30:00", 305),
        Arguments.of("2026-10-25T02:30:00", 308));
  }

  @ParameterizedTest(name = "« {0} »")
  @MethodSource("dueDates")
  @DisplayName("SC-IMPORT-018 dates ISO : chiffres du texte avec Z ou décalage, Paris sinon")
  void wallTimeSameAsPhp(String text, int cardNumber) {
    JsonNode edge =
        PhpOracle.results("t0-import.json").stream()
            .filter(r -> r.get("name").asString().equals("edge"))
            .findFirst()
            .orElseThrow()
            .get("result");
    String expected = null;
    for (JsonNode c : edge.get("cards")) {
      if (c.get("number").asInt() == cardNumber) {
        expected = c.get("due_date").asString();
      }
    }
    assertThat(expected).isNotNull();
    assertThat(TrelloDates.wallTime(text, PARIS)).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"pas une date", "2026-13-45", "x"})
  @DisplayName(
      "SC-IMPORT-018 EI2/ID3 date illisible : PHP lève (500), import-service refuse en 400")
  void unreadableDate(String text) {
    assertThatThrownBy(() -> TrelloDates.wallTime(text, PARIS))
        .isInstanceOf(ImportValidationException.class)
        .hasMessage(Fixtures.NOT_AN_EXPORT);
  }

  @ParameterizedTest
  @CsvSource({
    "2026-03-29T02:30:00, 2026-03-29 03:30:00",
    "2026-03-29T03:30:00, 2026-03-29 03:30:00",
    "2026-10-25T02:30:00, 2026-10-25 02:30:00"
  })
  @DisplayName("SC-IMPORT-018 heure inexistante de mars décalée vers l'avant, ambiguë d'octobre inchangée")
  void daylightSavingEdges(String text, String expected) {
    assertThat(TrelloDates.wallTime(text, PARIS)).isEqualTo(expected);
  }
}
