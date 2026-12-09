package com.taskora.attachment.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.attachment.support.PhpOracle;
import com.taskora.attachment.support.T1Oracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-ATTACH-006 (download) — O15 : {@code Request::create('/uploads/x?'.$qs)->query->getBoolean(
 * 'download')} exécuté par le vrai code de Symfony ({@code t1-download-flag.json}) ; {@link
 * DownloadFlag} donne {@code TRUE}/{@code FALSE} quand PHP rend un booléen, {@code INVALID} quand
 * PHP lève {@code BadRequestException}. 0 écart.
 */
class DownloadFlagOracleTest {
  static Stream<Arguments> cases() {
    return T1Oracle.results("t1-download-flag.json").stream()
        .map(r -> Arguments.of(PhpOracle.str(r.get("input")), r));
  }

  @ParameterizedTest(name = "?{0}")
  @MethodSource("cases")
  @DisplayName("SC-ATTACH-006 — O15 : DownloadFlag identique à getBoolean('download') de Symfony")
  void sameAsSymfony(String query, JsonNode oracle) {
    DownloadFlag expected;
    if (PhpOracle.threw(oracle)) {
      assertThat(oracle.get("exception").asString()).endsWith("BadRequestException");
      expected = DownloadFlag.INVALID;
    } else {
      expected = PhpOracle.value(oracle).asBoolean() ? DownloadFlag.TRUE : DownloadFlag.FALSE;
    }
    assertThat(DownloadFlag.parse(query)).as("?%s", query).isEqualTo(expected);
  }

  @Test
  @DisplayName(
      "SC-ATTACH-006 — O15 : le jeu Q contient les 38 entrées de l'ordre (jamais retirées)")
  void caseSetIsComplete() {
    assertThat(T1Oracle.results("t1-download-flag.json")).hasSizeGreaterThanOrEqualTo(38);
  }
}
