package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PhpOracle;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/**
 * SC-NOTIF-012 — {@code PhpParseUrl} identique à {@code parse_url} (oracle O1). Chaque entrée est
 * comparée octet pour octet (chaîne ISO-8859-1) ; les entrées UTF-8 le sont aussi en chaîne Java.
 */
class PhpParseUrlOracleTest {

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-endpoint.json").stream()
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  private static String text(JsonNode node, boolean latin1) {
    if (node == null || node.isNull()) {
      return null;
    }
    return new String(
        PhpOracle.bytes(node), latin1 ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
  }

  private static void check(JsonNode result, boolean latin1) {
    var actual = PhpParseUrl.parse(text(result.get("in"), latin1));
    JsonNode parts = result.get("parts");
    if (parts.isBoolean()) {
      assertThat(actual).isEmpty();
      return;
    }
    assertThat(actual)
        .contains(
            new PhpParseUrl.Parts(
                text(parts.get("scheme"), latin1),
                text(parts.get("user"), latin1),
                text(parts.get("pass"), latin1),
                text(parts.get("host"), latin1),
                PhpOracle.integer(parts.get("port")),
                text(parts.get("path"), latin1),
                text(parts.get("query"), latin1),
                text(parts.get("fragment"), latin1)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-NOTIF-012 composants identiques à parse_url")
  void sameAsPhp(String id, JsonNode result) {
    check(result, true);
    if (!PhpOracle.isBinary(result.get("in"))) {
      check(result, false);
    }
  }
}
