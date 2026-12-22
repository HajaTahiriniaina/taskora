package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.PhpOracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-IMPORT-012, SC-IMPORT-030 (critique, IF12) — {@code isTrelloFileUrl} contre le vrai PHP :
 * hôtes proches, schéma, port, identifiants, adresse IP, et l'ancrage {@code $} de PCRE (un retour
 * à la ligne final est accepté par PHP, pas un second contenu).
 */
class TrelloFileUrlOracleTest {
  static Stream<Arguments> oracle() {
    return PhpOracle.results("t0-file-url.json").stream()
        .map(r -> Arguments.of(r.get("input").asString(), r.get("result").asBoolean()));
  }

  @ParameterizedTest(name = "{1} : {0}")
  @MethodSource("oracle")
  @DisplayName("SC-IMPORT-030 isTrelloFileUrl() : même verdict que PHP")
  void sameAsPhp(String url, boolean expected) {
    assertThat(TrelloFileUrl.isTrelloFileUrl(url)).isEqualTo(expected);
  }

  @ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(
      strings = {
        "https://169.254.169.254/1/cards/5f0b9c1a2d3e4f5061728394/attachments/5f0b9c1a2d3e4f5061728395/download/a",
        "http://trello.com/1/cards/5f0b9c1a2d3e4f5061728394/attachments/5f0b9c1a2d3e4f5061728395/download/a",
        "https://trello.com.evil.com/1/cards/5f0b9c1a2d3e4f5061728394/attachments/5f0b9c1a2d3e4f5061728395/download/a"
      })
  @DisplayName("SC-IMPORT-012 les trois URL de la spec ne sont jamais des fichiers Trello")
  void specUrlsRefused(String url) {
    assertThat(TrelloFileUrl.isTrelloFileUrl(url)).isFalse();
  }
}
