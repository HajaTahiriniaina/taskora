package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.support.PhpOracle;
import com.taskora.imports.support.TrelloTestCredentials;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-007, SC-IMPORT-018, SC-IMPORT-031 — {@code assertCredentials} contre le vrai PHP
 * (clé {@code ^[a-f0-9]{32}$}, jeton {@code ^[A-Za-z0-9]{32,256}$}, ancrage {@code $} : un retour à
 * la ligne final est accepté) et {@code toString()} sans valeur.
 */
class TrelloCredentialsOracleTest {
  static Stream<Arguments> oracle() {
    return PhpOracle.results("t0-credentials.json").stream()
        .map(
            r -> {
              boolean threw = PhpOracle.threw(r);
              String shown = r.get("key").asString().replace("\n", "\\n");
              return Arguments.of(
                  r.get("key").asString(),
                  r.get("token").asString(),
                  threw ? r.get("message").asString() : null,
                  shown.length() > 12 ? shown.substring(0, 12) : shown);
            });
  }

  @ParameterizedTest(name = "clé « {3}… »")
  @MethodSource("oracle")
  @DisplayName("SC-IMPORT-018 assertCredentials() : même verdict et même message que PHP")
  void sameAsPhp(String key, String token, String expectedMessage, String label) {
    if (expectedMessage == null) {
      assertThatCode(() -> TrelloCredentials.assertCredentials(key, token)).doesNotThrowAnyException();
    } else {
      assertThatThrownBy(() -> TrelloCredentials.assertCredentials(key, token))
          .isInstanceOf(ImportValidationException.class)
          .hasMessage(expectedMessage);
    }
  }

  @Test
  @DisplayName("SC-IMPORT-007 message exact d'identifiants mal formés")
  void exactMessage() {
    assertThatThrownBy(() -> TrelloCredentials.assertCredentials("x", "y"))
        .hasMessage("Clé ou jeton Trello mal formé : copiez-les à nouveau depuis Trello.");
  }

  @Test
  @DisplayName("SC-IMPORT-031 toString() d'un TrelloCredentials ne contient ni la clé ni le jeton")
  void toStringMasked() {
    TrelloCredentials credentials =
        new TrelloCredentials(TrelloTestCredentials.KEY, TrelloTestCredentials.TOKEN);
    assertThat(credentials.toString())
        .isNotBlank()
        .doesNotContain(TrelloTestCredentials.KEY)
        .doesNotContain(TrelloTestCredentials.TOKEN);
    assertThat(String.valueOf(credentials.hashCode())).doesNotContain(TrelloTestCredentials.KEY);
  }

  @Test
  @DisplayName("SC-IMPORT-031 l'oracle couvre les cas de t0-cases.json")
  void oracleIsComplete() {
    JsonNode cases = PhpOracle.cases().get("credentials");
    assertThat(PhpOracle.results("t0-credentials.json")).hasSize(cases.size());
  }
}
