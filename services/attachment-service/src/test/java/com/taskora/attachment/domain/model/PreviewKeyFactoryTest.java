package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-ATTACH-054 — clé {@code AAAA/MM/<32 hex>/apercu.pdf}, mois de Paris à la conversion. */
class PreviewKeyFactoryTest {
  private static final String HEX = "0123456789abcdef0123456789abcdef";

  @ParameterizedTest(name = "{0}")
  @CsvSource({"2026-12, 2026/12", "2027-01, 2027/01", "2026-09, 2026/09", "2030-10, 2030/10"})
  @DisplayName("SC-ATTACH-054 clé exacte : année, mois sur deux chiffres, aléa, apercu.pdf")
  void exactKey(String month, String prefix) {
    assertThat(PreviewKeyFactory.create(HEX, YearMonth.parse(month)).value())
        .isEqualTo(prefix + "/" + HEX + "/apercu.pdf");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "ffffffffffffffffffffffffffffffff",
    "00000000000000000000000000000000",
    "a1b2c3d4e5f60718293a4b5c6d7e8f90"
  })
  @DisplayName("SC-ATTACH-054 la clé est conforme à KeyPattern")
  void matchesKeyPattern(String hex) {
    assertThat(KeyPattern.matches(PreviewKeyFactory.create(hex, YearMonth.of(2026, 12)).value()))
        .isTrue();
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "2026-11-30T22:59:59Z, 2026/11",
    "2026-11-30T23:00:00Z, 2026/12",
    "2026-06-30T21:59:59Z, 2026/06",
    "2026-06-30T22:00:00Z, 2026/07",
    "2026-12-31T23:30:00Z, 2027/01"
  })
  @DisplayName("SC-ATTACH-054 passage de mois : le mois est celui de Paris (hiver, été, année)")
  void parisMonth(String instant, String prefix) {
    LegacyClock clock =
        new LegacyClock(
            Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), ZoneId.of("Europe/Paris"));
    assertThat(PreviewKeyFactory.create(HEX, clock.month()).value())
        .isEqualTo(prefix + "/" + HEX + "/apercu.pdf");
  }
}
