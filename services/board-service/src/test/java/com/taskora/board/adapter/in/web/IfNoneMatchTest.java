package com.taskora.board.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-MOB-032 (unitaire) — comparaison faible de {@code If-None-Match} (RFC 9110 §13.1.2). */
class IfNoneMatchTest {
  private static final String ETAG = "\"abc\"";

  @ParameterizedTest
  @ValueSource(
      strings = {
        "\"abc\"",
        "W/\"abc\"",
        "\"x\",\"abc\"",
        "\"x\" , W/\"abc\" , \"y\"",
        "\"a,b\", \"abc\"",
        ", \"abc\",",
        "\t\"abc\" ",
        "*",
        " * "
      })
  @DisplayName("SC-MOB-032 — fort, faible, liste ou * : reconnu")
  void matches(String header) {
    assertThat(IfNoneMatch.matches(List.of(header), ETAG)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        " ",
        ",",
        "abc",
        "\"ABC\"",
        "\"abc",
        "abc\"",
        "w/\"abc\"",
        "W/ \"abc\"",
        "\"abc\"x",
        "\"x\" \"abc\"",
        "\"x, \"abc\"",
        "\"*\"",
        "\"x\", *",
        "\"\""
      })
  @DisplayName("SC-MOB-032 — autre valeur ou valeur mal formée : ignorée")
  void doesNotMatch(String header) {
    assertThat(IfNoneMatch.matches(List.of(header), ETAG)).isFalse();
  }

  @Test
  @DisplayName("SC-MOB-032 — aucune ligne, ou plusieurs")
  void lines() {
    assertThat(IfNoneMatch.matches(List.of(), ETAG)).isFalse();
    assertThat(IfNoneMatch.matches(List.of("\"x\"", "W/\"abc\""), ETAG)).isTrue();
  }

  @Test
  @DisplayName("SC-MOB-032 — très longue liste : réponse sans erreur")
  void longList() {
    String many = String.join(", ", Collections.nCopies(5_000, "W/\"x\""));
    assertThat(IfNoneMatch.matches(List.of(many), ETAG)).isFalse();
    assertThat(IfNoneMatch.matches(List.of(many + ", \"abc\""), ETAG)).isTrue();
  }
}
