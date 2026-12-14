package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-ATTACH-006 (download) — {@link DownloadFlag#parse(String)} : {@code InputBag::getBoolean} sur
 * la chaîne de requête brute, jeu Q d'attachment-migration.md §12.5 (les valeurs attendues sont
 * celles de l'oracle O15, relues dans {@code DownloadFlagOracleTest}). Règles de {@code parse_str}
 * (décodage {@code +} et {@code %xx}, dernière occurrence gagnante, tableau) et de {@code
 * FILTER_VALIDATE_BOOL}.
 */
class DownloadFlagTest {
  static Stream<Arguments> table() {
    return Stream.of(
        Arguments.of("download=1", DownloadFlag.TRUE),
        Arguments.of("download=true", DownloadFlag.TRUE),
        Arguments.of("download=TRUE", DownloadFlag.TRUE),
        Arguments.of("download=True", DownloadFlag.TRUE),
        Arguments.of("download=on", DownloadFlag.TRUE),
        Arguments.of("download=ON", DownloadFlag.TRUE),
        Arguments.of("download=yes", DownloadFlag.TRUE),
        Arguments.of("download=Yes", DownloadFlag.TRUE),
        Arguments.of("download=%201%20", DownloadFlag.TRUE),
        Arguments.of("download=+1+", DownloadFlag.TRUE),
        Arguments.of("download=tru%65", DownloadFlag.TRUE),
        Arguments.of("other=1&download=yes", DownloadFlag.TRUE),
        Arguments.of("download=0&download=1", DownloadFlag.TRUE),
        Arguments.of("download=0", DownloadFlag.FALSE),
        Arguments.of("download=false", DownloadFlag.FALSE),
        Arguments.of("download=off", DownloadFlag.FALSE),
        Arguments.of("download=no", DownloadFlag.FALSE),
        Arguments.of("download=nO", DownloadFlag.FALSE),
        Arguments.of("download=", DownloadFlag.FALSE),
        Arguments.of("download", DownloadFlag.FALSE),
        Arguments.of("download=1&download=0", DownloadFlag.FALSE),
        Arguments.of("Download=1", DownloadFlag.FALSE),
        Arguments.of("other=1", DownloadFlag.FALSE),
        Arguments.of("", DownloadFlag.FALSE),
        Arguments.of("download=abc", DownloadFlag.INVALID),
        Arguments.of("download=2", DownloadFlag.INVALID),
        Arguments.of("download=-1", DownloadFlag.INVALID),
        Arguments.of("download=y", DownloadFlag.INVALID),
        Arguments.of("download=oui", DownloadFlag.INVALID),
        Arguments.of("download=null", DownloadFlag.INVALID),
        Arguments.of("download=1.0", DownloadFlag.INVALID),
        Arguments.of("download=%00", DownloadFlag.INVALID),
        Arguments.of("download=1%00", DownloadFlag.INVALID),
        Arguments.of("download[]=1", DownloadFlag.INVALID),
        Arguments.of("download[a]=1", DownloadFlag.INVALID),
        Arguments.of("download=1&download[]=0", DownloadFlag.INVALID));
  }

  @ParameterizedTest(name = "[{index}] ?{0} → {1}")
  @MethodSource("table")
  @DisplayName("SC-ATTACH-006 — download : table du jeu Q (getBoolean de Symfony)")
  void table(String rawQuery, DownloadFlag expected) {
    assertThat(DownloadFlag.parse(rawQuery)).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-ATTACH-006 — download : chaîne de requête absente (nulle) = affichage permis")
  void nullQuery() {
    assertThat(DownloadFlag.parse(null)).isEqualTo(DownloadFlag.FALSE);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — download : jamais de lecture par request.getParameter, la fonction ne"
          + " dépend que de la chaîne brute (une très longue chaîne reste traitée)")
  void longQuery() {
    String noise = "a=" + "x".repeat(60_000) + "&";
    assertThat(DownloadFlag.parse(noise + "download=1")).isEqualTo(DownloadFlag.TRUE);
    assertThat(DownloadFlag.parse(noise + "download=zzz")).isEqualTo(DownloadFlag.INVALID);
  }
}
