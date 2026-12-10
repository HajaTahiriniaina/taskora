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
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-TRASH-008 (affichage de la date de purge, B-ADR-11 §3) — {@code deletedAt} et {@code purgeAt}
 * affichés par la corbeille égalent la sortie de Symfony ({@code t5-threshold.json}, section {@code
 * display}, générée par le vrai PHP). Seul écart déclaré (Q-T0-2) : sur l'heure ambiguë d'octobre
 * (D02, D03, D04, D07), {@code deletedAt} sort en {@code +02:00} chez board-service et {@code
 * +01:00} chez Doctrine ; {@code purgeAt} est identique partout. Aucun autre cas n'est toléré.
 */
class TrashDisplayOracleTest {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final Set<String> KNOWN_GAP_Q_T0_2 = Set.of("D02", "D03", "D04", "D07");

  /**
   * Second écart, constaté par BackTesteur en T5 (Q-T0-3, à soumettre à Paul) : heure murale
   * inexistante de mars (D06, D08). Doctrine décale {@code deletedAt} à 03:30 puis ajoute 30 jours
   * (purgeAt 03:30) ; {@code LegacyClock#purgeAt} ajoute 30 jours à l'heure murale lue (02:30). Le
   * test fige l'écart pour qu'il ne change pas en silence ; il n'est pas corrigé par T5 (T1 hors
   * périmètre).
   */
  private static final Set<String> KNOWN_GAP_Q_T0_3 = Set.of("D06", "D08");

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
      "SC-TRASH-008 — deletedAt et purgeAt de la corbeille égalent l'oracle PHP (13 cas) ; seul écart toléré : deletedAt des heures ambiguës D02, D03, D04, D07 (Q-T0-2)")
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
                if (KNOWN_GAP_Q_T0_3.contains(id)) {
                  assertThat(purgeAt.toLocalDateTime()).isEqualTo(wall.plusDays(30));
                  assertThat(d.get("purgeAt").asText()).contains("T03:30:00");
                } else {
                  assertThat(purgeAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                      .as("%s purgeAt", id)
                      .isEqualTo(d.get("purgeAt").asText());
                }
                if (KNOWN_GAP_Q_T0_2.contains(id)) {
                  // écart connu : même heure murale, décalage +02:00 (board) contre +01:00
                  // (Doctrine)
                  assertThat(deletedAt.toLocalDateTime()).isEqualTo(wall);
                  assertThat(d.get("deletedAt").asText()).endsWith("+01:00");
                  assertThat(deletedAt.getOffset()).isEqualTo(ZoneOffset.ofHours(2));
                } else {
                  assertThat(deletedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                      .as("%s deletedAt", id)
                      .isEqualTo(d.get("deletedAt").asText());
                }
              }));
    }
    assertThat(tests).hasSize(13);
    return tests;
  }

  @TestFactory
  @DisplayName(
      "SC-TRASH-008 — l'oracle contient bien les 4 cas de l'écart Q-T0-2 et aucun autre cas divergent")
  List<DynamicTest> gapIsExactlyTheDeclaredOnes() throws IOException {
    List<String> diverging = new ArrayList<>();
    for (JsonNode d : display()) {
      LocalDateTime wall = LocalDateTime.parse(d.get("deletedAtDb").asText(), DB);
      String ours = clock().fromWall(wall).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
      if (!ours.equals(d.get("deletedAt").asText())) {
        diverging.add(d.get("id").asText());
      }
    }
    List<String> divergingPurge = new ArrayList<>();
    for (JsonNode d : display()) {
      LocalDateTime wall = LocalDateTime.parse(d.get("deletedAtDb").asText(), DB);
      String ours = clock().purgeAt(wall).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
      if (!ours.equals(d.get("purgeAt").asText())) {
        divergingPurge.add(d.get("id").asText());
      }
    }
    return List.of(
        DynamicTest.dynamicTest(
            "deletedAt : écart exactement D02, D03, D04, D07",
            () -> assertThat(diverging).containsExactlyInAnyOrderElementsOf(KNOWN_GAP_Q_T0_2)),
        DynamicTest.dynamicTest(
            "purgeAt : écart exactement D06, D08 (Q-T0-3)",
            () ->
                assertThat(divergingPurge).containsExactlyInAnyOrderElementsOf(KNOWN_GAP_Q_T0_3)));
  }
}
