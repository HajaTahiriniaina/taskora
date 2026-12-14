package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.adapter.out.push.Aes128GcmEncryptor;
import com.taskora.notification.support.Browser;
import com.taskora.notification.support.PhpOracle;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** SC-NOTIF-011 — charge utile Web Push identique à l'oracle O3. */
class PushPayloadOracleTest {

  private static NotificationType type(String value) {
    return NotificationType.valueOf(value.toUpperCase(Locale.ROOT));
  }

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-payload.json").stream()
        .filter(r -> !"p-test".equals(r.get("id").asString()))
        .filter(r -> !r.get("value").get("queued").isEmpty())
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-NOTIF-011 octets et arbre identiques à Notifier::notify puis flush")
  void sameAsNotifier(String id, JsonNode result) {
    JsonNode in = result.get("in");
    JsonNode board = in.get("board");
    PushPayload payload =
        PushPayload.of(
            type(in.get("type").asString()),
            PhpOracle.str(in.get("message")),
            board.isNull() ? null : board.get("id").asInt(),
            board.isNull() ? null : PhpOracle.str(board.get("title")),
            PhpOracle.integer(in.get("cardId")));
    String actual = payload.json();
    for (JsonNode queued : result.get("value").get("queued")) {
      String expected = queued.get("json").asString();
      assertThat(PhpOracle.JSON.readTree(actual)).isEqualTo(PhpOracle.JSON.readTree(expected));
      assertThat(actual).isEqualTo(expected);
    }
  }

  @Test
  @DisplayName("SC-NOTIF-011 notification de test : sans type, barres obliques échappées")
  void testNotification() {
    JsonNode result =
        PhpOracle.results("t0-payload.json").stream()
            .filter(r -> "p-test".equals(r.get("id").asString()))
            .findFirst()
            .orElseThrow();
    String expected = result.get("value").get("queued").get(0).get("json").asString();
    String actual = PushPayload.test().json();
    assertThat(actual).isEqualTo(expected).contains("\\/profile").doesNotContain("\"type\"");
  }

  @Test
  @DisplayName("SC-NOTIF-011 le jeu P couvre au moins 30 cas et les 7 types")
  void corpus() {
    assertThat(cases().count()).isGreaterThanOrEqualTo(30);
    assertThat(
            PhpOracle.results("t0-payload.json").stream()
                .map(r -> r.get("in").get("type"))
                .filter(Objects::nonNull)
                .map(JsonNode::asString)
                .distinct())
        .hasSize(7);
  }

  @ParameterizedTest
  @EnumSource(NotificationType.class)
  @DisplayName("SC-NOTIF-011 valeur et étiquette sans carte de chaque type")
  void typeValue(NotificationType type) {
    assertThat(type.value()).isEqualTo(type.name().toLowerCase(Locale.ROOT));
    PushPayload p = PushPayload.of(type, "m", null, null, null);
    assertThat(p.title()).isEqualTo("Taskora");
    assertThat(p.url()).isEqualTo("/boards");
    assertThat(p.tag()).isEqualTo(type.value());
    assertThat(p.type()).isEqualTo(type.value());
  }

  @Test
  @DisplayName("SC-NOTIF-011 message de 500 caractères de 3 octets : chiffré sous 4 096 octets")
  void encryptedSizeBound() {
    String message = "€".repeat(500);
    String json =
        PushPayload.of(NotificationType.CARD_COMMENT, message, 1, "€".repeat(160), 2).json();
    byte[] payload = json.getBytes(StandardCharsets.UTF_8);
    Browser browser = Browser.create();
    byte[] body =
        new Aes128GcmEncryptor(new SecureRandom())
            .encrypt(payload, browser.p256dh(), browser.auth());
    assertThat(body.length).isLessThan(4096);
    assertThat(browser.decrypt(body).payload()).isEqualTo(payload);
  }
}
