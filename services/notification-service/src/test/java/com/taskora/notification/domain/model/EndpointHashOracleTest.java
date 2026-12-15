package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PhpOracle;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** SC-NOTIF-012 — {@code endpointHash} identique à {@code PushSubscription::hash} (oracle O5). */
class EndpointHashOracleTest {

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-hash.json").stream()
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-NOTIF-012 hachage identique à PushSubscription::hash")
  void sameHash(String id, JsonNode result) {
    String expected = result.get("value").asString();
    assertThat(EndpointHash.of(PhpOracle.bytes(result.get("in")))).isEqualTo(expected);
    if (!PhpOracle.isBinary(result.get("in"))) {
      assertThat(EndpointHash.of(result.get("in").asString())).isEqualTo(expected);
    }
  }
}
