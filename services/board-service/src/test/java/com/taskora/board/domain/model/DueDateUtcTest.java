package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.board.domain.exception.ValidationException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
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
 * Analyse de {@code dueDate} (E8, E31, B-ADR-11 point 2) : l'instant reçu est écrit comme heure
 * murale UTC, jamais décalé vers Paris ; toute valeur hors du contrat est refusée.
 */
class DueDateUtcTest {

  static Stream<Arguments> validDates() {
    return Stream.of(
        Arguments.of(
            "2026-12-01T16:00:00.000Z",
            "2026-12-01T16:00:00",
            "SC-CARD-042 — l'instant choisi à Paris (17:00 +01:00) envoyé en Z est conservé"),
        Arguments.of(
            "2026-12-01T17:00:00+01:00",
            "2026-12-01T16:00:00",
            "SC-CARD-013 — la valeur de SC-CARD-013 (+01:00) devient 16:00 UTC"),
        Arguments.of("2026-12-01T16:00:00Z", "2026-12-01T16:00:00", "sans fraction"),
        Arguments.of("2026-12-01T16:00Z", "2026-12-01T16:00:00", "sans secondes"),
        Arguments.of("2026-12-01T16:00", "2026-12-01T16:00:00", "sans zone : UTC"),
        Arguments.of("2026-12-01T16:00:30", "2026-12-01T16:00:30", "sans zone, avec secondes"),
        Arguments.of("2026-12-01", "2026-12-01T00:00:00", "date seule : minuit UTC"),
        Arguments.of(
            "2026-12-01T16:00:00.999Z", "2026-12-01T16:00:00", "fraction ignorée, jamais arrondie"),
        Arguments.of(
            "2026-12-01T16:00:00.123456789Z", "2026-12-01T16:00:00", "fraction de 9 chiffres"),
        Arguments.of("2026-12-01T10:00:00-05:00", "2026-12-01T15:00:00", "décalage négatif"),
        Arguments.of("2026-12-01T16:00:00+00:00", "2026-12-01T16:00:00", "décalage nul"),
        Arguments.of("2026-12-01T23:30:00-01:00", "2026-12-02T00:30:00", "passage au jour suivant"),
        Arguments.of(
            "2026-07-01T17:00:00+02:00", "2026-07-01T15:00:00", "heure d'été de Paris (+02:00)"),
        Arguments.of(
            "2026-03-29T03:30:00+02:00", "2026-03-29T01:30:00", "jour du passage à l'heure d'été"),
        Arguments.of(
            "2026-10-25T02:30:00+02:00",
            "2026-10-25T00:30:00",
            "heure ambiguë d'octobre, première occurrence"),
        Arguments.of(
            "2026-10-25T02:30:00+01:00",
            "2026-10-25T01:30:00",
            "heure ambiguë d'octobre, seconde occurrence"),
        Arguments.of("2028-02-29T12:00:00Z", "2028-02-29T12:00:00", "29 février bissextile"));
  }

  @ParameterizedTest(name = "{0} → {1} UTC ({2})")
  @MethodSource("validDates")
  @DisplayName("SC-CARD-042 — dueDate ISO 8601 → heure murale UTC écrite dans card.due_date (E31)")
  void parsesIsoDates(String raw, String expectedUtcWall, String why) {
    DueDateInput input = DueDateInput.parse(raw);
    assertThat(input.isRemoval()).isFalse();
    assertThat(input.utcWall()).isEqualTo(LocalDateTime.parse(expectedUtcWall));
    assertThat(input.instant())
        .isEqualTo(LocalDateTime.parse(expectedUtcWall).toInstant(java.time.ZoneOffset.UTC));
  }

  @Test
  @DisplayName(
      "SC-CARD-042 — l'instant de 17:00 à Paris (hiver) et de 18:00 à Paris (été) ne glissent pas d'une heure")
  void noParisShiftBetweenWinterAndSummer() {
    assertThat(DueDateInput.parse("2026-12-01T16:00:00.000Z").instant())
        .isEqualTo(Instant.parse("2026-12-01T16:00:00Z"));
    assertThat(DueDateInput.parse("2026-07-01T16:00:00.000Z").instant())
        .isEqualTo(Instant.parse("2026-07-01T16:00:00Z"));
    assertThat(DueDateInput.parse("2026-07-01T16:00:00.000Z").utcWall())
        .isEqualTo(LocalDateTime.parse("2026-07-01T16:00:00"));
  }

  static Stream<Arguments> falsyValues() {
    return Stream.of(
            null, "", "0", 0, 0L, 0.0, false, List.of(), new LinkedHashMap<String, Object>())
        .map(v -> Arguments.of((Object) v));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("falsyValues")
  @DisplayName(
      "SC-CARD-013 — dueDate « falsy » (null, \"\", \"0\", 0, false, []) → échéance retirée")
  void falsyRemovesTheDueDate(Object raw) {
    DueDateInput input = DueDateInput.parse(raw);
    assertThat(input.isRemoval()).isTrue();
    assertThat(input.instant()).isNull();
  }

  static Stream<Object> invalidValues() {
    Map<String, Object> object = new LinkedHashMap<>();
    object.put("a", 1);
    return Stream.of(
        "pas-une-date",
        "2026-13-01",
        "2026-12-32",
        "2026-02-30",
        "2026-12-01T25:00:00Z",
        "2026-12-01T16:61:00Z",
        "2026-12-01T16:00:00+25:00",
        "2026-12-01T16:00:00+0100",
        "2026-12-01T16:00:00 Z",
        "2026-12-01 16:00:00",
        "2026-12-01T16:00:00.Z",
        "2026-12-01T16:00:00Zjunk",
        "tomorrow",
        "now",
        "@1700000000",
        "12/01/2026",
        "01.12.2026",
        "20261201",
        "2026-12",
        "2026",
        "0.0",
        "00",
        "-1",
        " ",
        "false",
        "null",
        1,
        1700000000,
        1.5,
        true,
        List.of("2026-12-01"),
        object);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidValues")
  @DisplayName(
      "SC-CARD-014 — dueDate invalide → 400 « Date invalide. » (E8), jamais une autre erreur")
  void invalidDatesAreRejected(Object raw) {
    assertThatThrownBy(() -> DueDateInput.parse(raw))
        .isInstanceOf(ValidationException.class)
        .hasMessage("Date invalide.");
  }

  @ParameterizedTest
  @ValueSource(strings = {"2026-12-01T16:00:00.000Z", "2026-07-01T15:00:00+00:00"})
  @DisplayName("SC-CARD-042 — heure murale UTC : aucun décalage de fuseau selon la JVM")
  void utcWallDoesNotDependOnTheDefaultZone(String raw) {
    java.util.TimeZone previous = java.util.TimeZone.getDefault();
    try {
      java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Auckland"));
      LocalDateTime wall = DueDateInput.parse(raw).utcWall();
      assertThat(wall.toLocalDate().toString()).isEqualTo(raw.substring(0, 10));
      assertThat(wall.getHour()).isIn(15, 16);
    } finally {
      java.util.TimeZone.setDefault(previous);
    }
  }
}
