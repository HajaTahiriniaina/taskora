package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.PhpOracle;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-018 (critique), SC-IMPORT-005 — {@code TrelloImporter::norm} à la parité de PHP, dont
 * la translittération de libiconv (l'image {@code api} translittère « é » en {@code 'e} : l'oracle
 * fait foi, I-ADR-7 n'admet aucune divergence).
 */
class TrelloNameNormalizerOracleTest {
  static Stream<Arguments> oracle() {
    return PhpOracle.results("t0-norm.json").stream()
        .map(r -> Arguments.of(r.get("input").asString(), r.get("result").asString()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("oracle")
  @DisplayName("SC-IMPORT-018 norm() rend ce que rend PHP")
  void sameAsPhp(String input, String expected) {
    assertThat(TrelloNameNormalizer.normalize(input)).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-IMPORT-018 l'oracle couvre toutes les entrées du jeu de cas")
  void oracleIsComplete() {
    JsonNode cases = PhpOracle.cases().get("norm");
    assertThat(PhpOracle.results("t0-norm.json")).hasSize(cases.size());
  }

  @Test
  @DisplayName(
      "SC-IMPORT-005 deux graphies d'un même nom ne se rapprochent que si PHP les rapproche")
  void accentedAndPlainSpellings() {
    List<JsonNode> results = PhpOracle.results("t0-norm.json");
    String accented = null;
    String plain = null;
    for (JsonNode r : results) {
      if (r.get("input").asString().equals("Élodie Durand")) {
        accented = r.get("result").asString();
      }
      if (r.get("input").asString().equals("elodie durand")) {
        plain = r.get("result").asString();
      }
    }
    assertThat(TrelloNameNormalizer.normalize("Élodie Durand")).isEqualTo(accented);
    assertThat(TrelloNameNormalizer.normalize("elodie  DURAND ")).isEqualTo(plain);
    // L'image api translittère « É » en « 'E » : les deux graphies ne se rapprochent pas.
    assertThat(accented).isNotEqualTo(plain);
  }
}
