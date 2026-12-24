package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-IMPORT-006 (IF14) — cas de l'oracle PHP d'import-service, lus à leur place (source unique),
 * appliqués à la copie de {@code CardLinkRewriter} du domaine de board-service (I-ADR-10).
 */
class CardLinkRewriterTest {
  private static final Path ORACLE = Path.of("../import-service/src/test/resources/php-oracle");
  private static final long BOARD = 9_000_000L;
  private static final long CARD_BASE = 1_000_000L;

  private static JsonNode read(String file) {
    try {
      return JsonMapper.builder().build().readTree(Files.readString(ORACLE.resolve(file)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Map<String, Long> cardIds() {
    Map<String, Long> ids = new HashMap<>();
    read("t0-cases.json")
        .get("linkShortLinks")
        .properties()
        .forEach(e -> ids.put(e.getKey(), CARD_BASE + e.getValue().asLong()));
    return ids;
  }

  static Stream<Arguments> oracle() {
    List<Arguments> out = new ArrayList<>();
    for (JsonNode r : read("t0-links.json").get("results")) {
      out.add(
          Arguments.of(
              r.get("input").asString(),
              r.get("result").get("comment").asString(),
              r.get("result").get("cardLinks").asInt() / 2));
    }
    return out.stream();
  }

  @ParameterizedTest(name = "« {0} »")
  @MethodSource("oracle")
  @DisplayName("SC-IMPORT-006 rewrite() rend le texte et le nombre de liens que rend PHP")
  void sameAsPhp(String input, String expectedText, int expectedCount) {
    CardLinkRewriter.Result result = CardLinkRewriter.rewrite(input, BOARD, cardIds()::get);
    String text =
        Pattern.compile("/boards/" + BOARD + "\\?card=(\\d+)")
            .matcher(String.valueOf(result.text()))
            .replaceAll(m -> "/boards/@B?card=@C" + (Long.parseLong(m.group(1)) - CARD_BASE));
    assertThat(text).isEqualTo(expectedText);
    assertThat(result.count()).isEqualTo(expectedCount);
  }

  @Test
  @DisplayName("SC-IMPORT-006 une description absente reste absente, sans lien compté")
  void nullText() {
    CardLinkRewriter.Result result = CardLinkRewriter.rewrite(null, BOARD, cardIds()::get);
    assertThat(result.text()).isNull();
    assertThat(result.count()).isZero();
  }
}
