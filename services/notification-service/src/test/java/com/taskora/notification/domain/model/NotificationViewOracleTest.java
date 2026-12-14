package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PhpOracle;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;

/** SC-NOTIF-010 — représentation JSON identique à {@code Presenter::notification} (oracle O4). */
class NotificationViewOracleTest {
  private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
  private static final DateTimeFormatter SQL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  static Stream<Arguments> cases() {
    return PhpOracle.results("t0-presenter.json").stream()
        .map(r -> Arguments.of(r.get("id").asString(), r));
  }

  private static NotificationRow row(JsonNode in) {
    JsonNode a = in.get("actor");
    JsonNode b = in.get("board");
    return new NotificationRow(
        in.get("id").asInt(),
        PhpOracle.str(in.get("type")),
        PhpOracle.str(in.get("message")),
        in.get("isRead").asInt() == 1,
        a.isNull()
            ? null
            : new UserSummary(
                a.get("id").asInt(),
                PhpOracle.str(a.get("name")),
                PhpOracle.str(a.get("email")),
                PhpOracle.str(a.get("avatarColor"))),
        b.isNull() ? null : b.get("id").asInt(),
        b.isNull() ? null : PhpOracle.str(b.get("title")),
        PhpOracle.integer(in.get("cardId")),
        LocalDateTime.parse(in.get("createdAt").asString(), SQL));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  @DisplayName("SC-NOTIF-010 arbre JSON identique à Presenter::notification")
  void sameTreeAsPresenter(String id, JsonNode result) {
    NotificationView view = NotificationView.of(row(result.get("in")), PARIS);
    JsonNode actual = PhpOracle.JSON.readTree(PhpOracle.JSON.writeValueAsString(view));
    assertThat(actual).isEqualTo(PhpOracle.JSON.readTree(result.get("value").asString()));
  }

  @Test
  @DisplayName("SC-NOTIF-010 le jeu R couvre au moins 25 lignes")
  void corpusSize() {
    assertThat(PhpOracle.results("t0-presenter.json")).hasSizeGreaterThanOrEqualTo(25);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    "2026-03-29T02:30:00, 2026-03-29T03:30:00+02:00",
    "2026-10-25T01:59:59, 2026-10-25T01:59:59+02:00",
    "2026-10-25T02:00:00, 2026-10-25T02:00:00+01:00",
    "2026-10-25T02:59:59, 2026-10-25T02:59:59+01:00",
    "2026-10-25T03:00:00, 2026-10-25T03:00:00+01:00",
    "2026-12-31T23:59:59, 2026-12-31T23:59:59+01:00",
    "2026-07-01T12:00:00, 2026-07-01T12:00:00+02:00"
  })
  @DisplayName("SC-NOTIF-010 createdAt en ATOM : heure ambiguë au décalage d'hiver (N-ADR-8)")
  void atom(String wall, String expected) {
    NotificationRow row =
        new NotificationRow(
            1, "card_due", "m", false, null, null, null, null, LocalDateTime.parse(wall));
    assertThat(NotificationView.of(row, PARIS).createdAt()).isEqualTo(expected);
  }
}
