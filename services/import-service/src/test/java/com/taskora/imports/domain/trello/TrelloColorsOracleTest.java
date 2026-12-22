package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.PhpOracle;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** SC-IMPORT-018 (IF10) — tables {@code COLORS} et {@code BACKGROUNDS} lues dans le vrai PHP. */
class TrelloColorsOracleTest {
  private static JsonNode oracle() {
    return PhpOracle.results("t0-colors.json").getFirst();
  }

  @Test
  @DisplayName("SC-IMPORT-018 les 30 couleurs Trello vers hexadécimal, identiques à PHP")
  void colors() {
    @SuppressWarnings("unchecked")
    Map<String, Object> expected = (Map<String, Object>) PhpOracle.java(oracle().get("colors"));
    assertThat(expected).hasSize(30);
    assertThat(TrelloColors.colors()).containsExactlyInAnyOrderEntriesOf(toStrings(expected));
  }

  @Test
  @DisplayName("SC-IMPORT-018 les fonds de tableau, identiques à PHP")
  void backgrounds() {
    @SuppressWarnings("unchecked")
    Map<String, Object> expected =
        (Map<String, Object>) PhpOracle.java(oracle().get("backgrounds"));
    assertThat(expected).hasSize(9);
    assertThat(TrelloColors.backgrounds()).containsExactlyInAnyOrderEntriesOf(toStrings(expected));
  }

  private static Map<String, String> toStrings(Map<String, Object> in) {
    Map<String, String> out = new java.util.LinkedHashMap<>();
    in.forEach((k, v) -> out.put(k, String.valueOf(v)));
    return out;
  }
}
