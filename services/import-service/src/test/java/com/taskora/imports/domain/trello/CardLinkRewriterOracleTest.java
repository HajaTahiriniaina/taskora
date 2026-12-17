package com.taskora.imports.domain.trello;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.imports.support.PhpOracle;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-IMPORT-006, SC-IMPORT-018 (IF14) — réécriture des liens internes {@code trello.com/c/<8
 * car.>}, mesurée sur le vrai import PHP (description et commentaire de la carte porteuse).
 */
class CardLinkRewriterOracleTest {
  private static final long BOARD = 9_000_000L;
  private static final long CARD_BASE = 1_000_000L;

  private static Map<String, Long> cardIds() {
    Map<String, Long> ids = new HashMap<>();
    PhpOracle.cases()
        .get("linkShortLinks")
        .properties()
        .forEach(e -> ids.put(e.getKey(), CARD_BASE + e.getValue().asLong()));
    return ids;
  }

  /** {@code /boards/9000000?card=1000012} devient la forme de l'oracle {@code /boards/@B?card=@C12}. */
  private static String toOracleForm(String text) {
    if (text == null) {
      return null;
    }
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("/boards/" + BOARD + "\\?card=(\\d+)").matcher(text);
    return m.replaceAll(r -> "/boards/@B?card=@C" + (Long.parseLong(r.group(1)) - CARD_BASE));
  }

  static Stream<Arguments> oracle() {
    return PhpOracle.results("t0-links.json").stream()
        .map(
            r -> {
              JsonNode result = r.get("result");
              return Arguments.of(
                  r.get("input").asString(),
                  result.get("comment").asString(),
                  result.get("cardLinks").asInt() / 2);
            });
  }

  @ParameterizedTest(name = "« {0} »")
  @MethodSource("oracle")
  @DisplayName("SC-IMPORT-006 rewrite() rend le texte et le nombre de liens que rend PHP")
  void sameAsPhp(String input, String expectedText, int expectedCount) {
    CardLinkRewriter.Result result = CardLinkRewriter.rewrite(input, BOARD, cardIds()::get);
    assertThat(toOracleForm(result.text())).isEqualTo(expectedText);
    assertThat(result.count()).isEqualTo(expectedCount);
  }

  @Test
  @DisplayName("SC-IMPORT-006 une description absente reste absente")
  void nullText() {
    CardLinkRewriter.Result result = CardLinkRewriter.rewrite(null, BOARD, cardIds()::get);
    assertThat(result.text()).isNull();
    assertThat(result.count()).isZero();
  }

  @Test
  @DisplayName("SC-IMPORT-006 lien vers une carte d'un autre tableau : inchangé, non compté")
  void otherBoardUnchanged() {
    CardLinkRewriter.Result result =
        CardLinkRewriter.rewrite("https://trello.com/c/ZzZz9999 autre tableau", BOARD, cardIds()::get);
    assertThat(result.text()).isEqualTo("https://trello.com/c/ZzZz9999 autre tableau");
    assertThat(result.count()).isZero();
  }
}
