package com.taskora.notification.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * SC-NOTIF-010 (R-N3, reprise de SC-ATTACH-029 / SC-BOARD-028), miroir de PHP aux changements
 * d'heure de Paris. Valeurs <b>mesurées le 15/12/2026</b> dans un conteneur jetable de l'image
 * {@code api} (PHP 8.4.28, {@code date.timezone = Europe/Paris} de {@code backend/docker/php.ini})
 * avec le type Doctrine {@code datetime_immutable} (lecture de la colonne) puis {@code modify('+30
 * days')} (purgeAt) ; voir docs/reviews/2026-12-15-board-heure-ambigue-octobre.md.
 *
 * <p>Mesure faite pour board-service et attachment-service, reprise ici : même {@code LegacyClock},
 * même PHP. Classe NOUVELLE : elle ne modifie pas {@code LegacyClockTest} de notification.
 */
class LegacyClockPhpParityTest {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final DateTimeFormatter ATOM = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

  /** {deletedAt lu (heure murale), deletedAt exposé, purgeAt exposé} mesurés chez PHP. */
  private static final List<String[]> PHP =
      List.of(
          row("2026-10-25T01:59:59", "2026-10-25T01:59:59+02:00", "2026-11-24T01:59:59+01:00"),
          row("2026-10-25T02:00:00", "2026-10-25T02:00:00+01:00", "2026-11-24T02:00:00+01:00"),
          row("2026-10-25T02:30:00", "2026-10-25T02:30:00+01:00", "2026-11-24T02:30:00+01:00"),
          row("2026-10-25T02:59:59", "2026-10-25T02:59:59+01:00", "2026-11-24T02:59:59+01:00"),
          row("2026-10-25T03:00:00", "2026-10-25T03:00:00+01:00", "2026-11-24T03:00:00+01:00"),
          row("2026-10-25T03:30:00", "2026-10-25T03:30:00+01:00", "2026-11-24T03:30:00+01:00"),
          row("2026-03-29T01:59:59", "2026-03-29T01:59:59+01:00", "2026-04-28T01:59:59+02:00"),
          row("2026-03-29T02:00:00", "2026-03-29T03:00:00+02:00", "2026-04-28T03:00:00+02:00"),
          row("2026-03-29T02:30:00", "2026-03-29T03:30:00+02:00", "2026-04-28T03:30:00+02:00"),
          row("2026-03-29T02:59:59", "2026-03-29T03:59:59+02:00", "2026-04-28T03:59:59+02:00"),
          row("2026-03-29T03:00:00", "2026-03-29T03:00:00+02:00", "2026-04-28T03:00:00+02:00"),
          // purgeAt qui tombe dans l'heure ambiguë : le +30 j garde le décalage d'origine (+02:00)
          row("2026-09-25T02:30:00", "2026-09-25T02:30:00+02:00", "2026-10-25T02:30:00+02:00"));

  private static String[] row(String wall, String deletedAt, String purgeAt) {
    return new String[] {wall, deletedAt, purgeAt};
  }

  private static LegacyClock clock() {
    return new LegacyClock(
        Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC), PARIS);
  }

  @TestFactory
  @DisplayName(
      "SC-NOTIF-010 — fromWall : heures ambiguë (octobre) et inexistante (mars) et voisines, comme PHP")
  List<DynamicTest> fromWallMatchesPhp() {
    return PHP.stream()
        .map(r ->
            DynamicTest.dynamicTest(
                "deletedAt " + r[0],
                () ->
                    assertThat(clock().fromWall(LocalDateTime.parse(r[0])).format(ATOM))
                        .isEqualTo(r[1])))
        .toList();
  }

  @TestFactory
  @DisplayName(
      "SC-NOTIF-010 — purgeAt : +30 jours sur la date lue (décalage d'origine gardé), comme PHP")
  List<DynamicTest> purgeAtMatchesPhp() {
    return PHP.stream()
        .map(r ->
            DynamicTest.dynamicTest(
                "purgeAt " + r[0],
                () ->
                    assertThat(clock().purgeAt(LocalDateTime.parse(r[0])).format(ATOM))
                        .isEqualTo(r[2])))
        .toList();
  }

  @TestFactory
  @DisplayName("SC-NOTIF-010 — instantOf suit fromWall : 02:30 le 25/10 = 01:30Z (PHP : +01:00)")
  List<DynamicTest> instantFollowsOffset() {
    return List.of(
        DynamicTest.dynamicTest(
            "heure ambiguë",
            () ->
                assertThat(clock().instantOf(LocalDateTime.parse("2026-10-25T02:30:00")))
                    .isEqualTo(Instant.parse("2026-10-25T01:30:00Z"))));
  }
}
