package com.taskora.board.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-TRASH-008 (affichage de la date de purge, B-ADR-11 §3) — {@code deletedAt} et {@code purgeAt}
 * affichés par la corbeille égalent la sortie de Symfony ({@code t5-threshold.json}, section {@code
 * display}, générée par le vrai PHP), pour les 13 cas, sans écart toléré. Les écarts Q-T0-2 (heure
 * ambiguë d'octobre) et Q-T0-3 (heure inexistante de mars) sont corrigés dans {@code LegacyClock}
 * (D-BOARD-OCT-1 = a, 15/12/2026).
 */
class TrashDisplayOracleTest {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");

  private static final DateTimeFormatter DB = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  private static List<JsonNode> display() throws IOException {
    try (InputStream in =
        TrashDisplayOracleTest.class.getResourceAsStream("/php-oracle/t5-threshold.json")) {
      assertThat(in).as("t5-threshold.json généré par le vrai PHP").isNotNull();
      List<JsonNode> out = new ArrayList<>();
      JsonMapper.builder().build().readTree(in).get("display").forEach(out::add);
      return out;
    }
  }

  private static LegacyClock clock() {
    return new LegacyClock(
        Clock.fixed(Instant.parse("2026-11-27T10:00:00Z"), ZoneOffset.UTC), PARIS);
  }

  @TestFactory
  @DisplayName(
      "SC-TRASH-008 — deletedAt et purgeAt de la corbeille égalent l'oracle PHP (13 cas), aucun écart toléré")
  List<DynamicTest> displayMatchesOracle() throws IOException {
    List<DynamicTest> tests = new ArrayList<>();
    for (JsonNode d : display()) {
      String id = d.get("id").asText();
      tests.add(
          DynamicTest.dynamicTest(
              id + " " + d.get("comment").asText(),
              () -> {
                LocalDateTime wall = LocalDateTime.parse(d.get("deletedAtDb").asText(), DB);
                OffsetDateTime deletedAt = clock().fromWall(wall);
                OffsetDateTime purgeAt = clock().purgeAt(wall);
                assertThat(purgeAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                    .as("%s purgeAt", id)
                    .isEqualTo(d.get("purgeAt").asText());
                assertThat(deletedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                    .as("%s deletedAt", id)
                    .isEqualTo(d.get("deletedAt").asText());
              }));
    }
    assertThat(tests).hasSize(13);
    return tests;
  }

  @TestFactory
  @DisplayName("SC-TRASH-008 — aucun cas ne diverge de l'oracle (deletedAt et purgeAt)")
  List<DynamicTest> noGap() throws IOException {
    List<String> diverging = new ArrayList<>();
    for (JsonNode d : display()) {
      LocalDateTime wall = LocalDateTime.parse(d.get("deletedAtDb").asText(), DB);
      String deleted = clock().fromWall(wall).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
      String purge = clock().purgeAt(wall).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
      if (!deleted.equals(d.get("deletedAt").asText())
          || !purge.equals(d.get("purgeAt").asText())) {
        diverging.add(d.get("id").asText());
      }
    }
    return List.of(DynamicTest.dynamicTest("aucun écart", () -> assertThat(diverging).isEmpty()));
  }
}
