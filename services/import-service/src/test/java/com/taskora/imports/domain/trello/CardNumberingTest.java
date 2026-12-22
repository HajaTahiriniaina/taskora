package com.taskora.imports.domain.trello;

import static com.taskora.imports.support.Fixtures.NOW;
import static com.taskora.imports.support.Fixtures.OWNER;
import static com.taskora.imports.support.Fixtures.PARIS;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.domain.model.TrelloImportCommand;
import com.taskora.imports.support.Fixtures;
import com.taskora.imports.support.PhpOracle;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-029 (critique, E14, EI3) et SC-IMPORT-002 — numérotation et {@code card_seq} : cas sans
 * doublon contre l'oracle PHP, cas du doublon (EI3) avec la valeur voulue.
 */
class CardNumberingTest {
  private static TrelloExportParser.Parsed parse(String export) {
    return new TrelloExportParser(PARIS)
        .parse(PhpOracle.export(export), OWNER, Fixtures.knownUsers(), NOW);
  }

  @Test
  @DisplayName(
      "SC-IMPORT-029 plus grand idShort 248 + carte sans idShort : numéros 1..248, 249, cardSeq 249,"
          + " nextCardNumber 250")
  void maxIdShort248AndCardWithoutIdShort() {
    TrelloExportParser.Parsed parsed = parse("numbering-248");
    List<Integer> numbers =
        parsed.command().cards().stream().map(TrelloImportCommand.Card::number).sorted().toList();
    assertThat(numbers).hasSize(249);
    assertThat(numbers.subList(0, 248))
        .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 248).boxed().toList());
    assertThat(numbers.get(248)).isEqualTo(249);
    TrelloImportCommand.Card withoutIdShort =
        parsed.command().cards().stream()
            .filter(c -> "sans idShort".equals(c.title()))
            .findFirst()
            .orElseThrow();
    assertThat(withoutIdShort.number()).isEqualTo(249);
    assertThat(parsed.command().cardSeq()).isEqualTo(249);
    assertThat(parsed.report().nextCardNumber()).isEqualTo(250);
  }

  @Test
  @DisplayName("SC-IMPORT-029 les mêmes nombres que le vrai PHP (cas sans doublon)")
  void sameAsPhpWithoutDuplicate() {
    JsonNode oracle =
        PhpOracle.results("t0-import.json").stream()
            .filter(r -> "numbering-248".equals(r.get("name").asString()))
            .findFirst()
            .orElseThrow()
            .get("result");
    TrelloExportParser.Parsed parsed = parse("numbering-248");
    List<Integer> phpNumbers = new java.util.ArrayList<>();
    oracle.get("cards").forEach(c -> phpNumbers.add(c.get("number").asInt()));
    assertThat(
            parsed.command().cards().stream()
                .map(TrelloImportCommand.Card::number)
                .collect(Collectors.toList()))
        .containsExactlyElementsOf(phpNumbers);
    assertThat(parsed.command().cardSeq()).isEqualTo(oracle.get("board").get("card_seq").asInt());
    assertThat(parsed.report().nextCardNumber())
        .isEqualTo(oracle.get("report").get("nextCardNumber").asInt());
  }

  @Test
  @DisplayName(
      "SC-IMPORT-029 EI3 deux cartes idShort 7 : PHP échoue (500), la seconde reçoit le numéro libre"
          + " suivant")
  void duplicateIdShortGetsNextFreeNumber() {
    JsonNode phpResult =
        PhpOracle.results("t0-import.json").stream()
            .filter(r -> "ei3-duplicate-idshort".equals(r.get("name").asString()))
            .findFirst()
            .orElseThrow();
    assertThat(PhpOracle.threw(phpResult)).as("PHP : violation d'unicité, 500").isTrue();
    assertThat(phpResult.get("exception").asString()).contains("UniqueConstraintViolation");

    TrelloExportParser.Parsed parsed = parse("ei3-duplicate-idshort");
    // Ordre de création : tri par [idList, pos] ; A (idShort 7), B (idShort 7), C (idShort 3).
    assertThat(parsed.command().cards().stream().map(TrelloImportCommand.Card::number))
        .containsExactly(7, 8, 3);
    assertThat(parsed.command().cardSeq()).isEqualTo(8);
    assertThat(parsed.report().nextCardNumber()).isEqualTo(9);
  }

  @Test
  @DisplayName("SC-IMPORT-029 aucun numéro en double dans une commande, quel que soit l'export")
  void numbersAreUnique() {
    for (String export : List.of("reference", "numbering-248", "edge", "ei3-duplicate-idshort")) {
      List<Integer> numbers =
          parse(export).command().cards().stream().map(TrelloImportCommand.Card::number).toList();
      assertThat(numbers).as(export).doesNotHaveDuplicates();
    }
  }
}
