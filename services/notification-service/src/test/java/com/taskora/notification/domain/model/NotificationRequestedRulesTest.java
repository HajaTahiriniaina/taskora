package com.taskora.notification.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PhpOracle;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-NOTIF-015 — corps {@code NotificationRequested/v1} : messages et ordre des contrôles de {@code
 * InternalNotificationController} (NF10, C-NF10). Seule divergence voulue : EN9.
 */
class NotificationRequestedRulesTest {
  private static final String ID = "0b6f7f0e-3c43-4b7a-9d55-1f0c2a9b8e11";
  private static final String VALID =
      "{\"eventId\":\""
          + ID
          + "\",\"type\":\"board_invite\",\"actorId\":1,"
          + "\"recipientIds\":[2,3],\"message\":\"m\",\"boardId\":4,\"cardId\":5}";

  /** EN9 (hypothèse retenue par Paul, à confirmer) : Symfony répond 500, Java 400. */
  private static final List<String> INTENTIONAL_DIVERGENCES =
      List.of("EN9 : eventId suivi d'un saut de ligne");

  private static NotificationRequestedRules.Outcome validate(String json) {
    return NotificationRequestedRules.validate(PhpOracle.JSON.readValue(json, Object.class));
  }

  private static String with(String field, String raw) {
    var tree = (tools.jackson.databind.node.ObjectNode) PhpOracle.JSON.readTree(VALID);
    if (raw == null) {
      tree.remove(field);
    } else {
      tree.set(field, PhpOracle.JSON.readTree(raw));
    }
    return PhpOracle.JSON.writeValueAsString(tree);
  }

  private static String required(String field) {
    return "Le champ \"" + field + "\" est obligatoire.";
  }

  private static String invalid(String field) {
    return "Le champ \"" + field + "\" est invalide.";
  }

  private static String ids(int count) {
    return IntStream.rangeClosed(1, count)
        .mapToObj(Integer::toString)
        .collect(Collectors.joining(",", "[", "]"));
  }

  @Test
  @DisplayName("SC-NOTIF-015 corps valide accepté, champs en plus ignorés")
  void accepted() {
    assertThat(validate(VALID))
        .isEqualTo(
            new NotificationRequestedRules.Accepted(
                ID, NotificationType.BOARD_INVITE, 1L, List.of(2L, 3L), "m", 4L, 5L));
    assertThat(validate(with("autre", "true")))
        .isInstanceOf(NotificationRequestedRules.Accepted.class);
  }

  @Test
  @DisplayName("SC-NOTIF-015 eventId en majuscules mis en minuscules")
  void lowerCasedEventId() {
    assertThat(validate(with("eventId", "\"" + ID.toUpperCase() + "\"")))
        .isInstanceOfSatisfying(
            NotificationRequestedRules.Accepted.class, a -> assertThat(a.eventId()).isEqualTo(ID));
  }

  @Test
  @DisplayName("SC-NOTIF-015 actorId nul, boardId et cardId absents ou nuls acceptés")
  void optionalFields() {
    var expected =
        new NotificationRequestedRules.Accepted(
            ID, NotificationType.BOARD_INVITE, null, List.of(2L, 3L), "m", null, null);
    String noRefs =
        "{\"eventId\":\""
            + ID
            + "\",\"type\":\"board_invite\",\"actorId\":null,"
            + "\"recipientIds\":[2,3],\"message\":\"m\"";
    assertThat(validate(noRefs + "}")).isEqualTo(expected);
    assertThat(validate(noRefs + ",\"boardId\":null,\"cardId\":null}")).isEqualTo(expected);
  }

  static Stream<Arguments> refused() {
    return Stream.of(
        Arguments.of("eventId", null, required("eventId")),
        Arguments.of("eventId", "null", required("eventId")),
        Arguments.of("eventId", "\"\"", required("eventId")),
        Arguments.of("eventId", "12", invalid("eventId")),
        Arguments.of("eventId", "\"abc\"", invalid("eventId")),
        Arguments.of("eventId", "\"" + ID + " \"", invalid("eventId")),
        Arguments.of("eventId", "\"" + ID + "\\n\"", invalid("eventId")),
        Arguments.of("type", null, required("type")),
        Arguments.of("type", "\"\"", required("type")),
        Arguments.of("type", "\"autre\"", invalid("type")),
        Arguments.of("type", "\"BOARD_INVITE\"", invalid("type")),
        Arguments.of("type", "1", invalid("type")),
        Arguments.of("actorId", null, required("actorId")),
        Arguments.of("actorId", "\"\"", required("actorId")),
        Arguments.of("actorId", "0", invalid("actorId")),
        Arguments.of("actorId", "-1", invalid("actorId")),
        Arguments.of("actorId", "\"1\"", invalid("actorId")),
        Arguments.of("actorId", "1.0", invalid("actorId")),
        Arguments.of("actorId", "99999999999999999999", invalid("actorId")),
        Arguments.of("recipientIds", null, required("recipientIds")),
        Arguments.of("recipientIds", "null", required("recipientIds")),
        Arguments.of("recipientIds", "\"\"", required("recipientIds")),
        Arguments.of("recipientIds", "[]", invalid("recipientIds")),
        Arguments.of("recipientIds", "{\"0\":2}", invalid("recipientIds")),
        Arguments.of("recipientIds", "2", invalid("recipientIds")),
        Arguments.of("recipientIds", "[0]", invalid("recipientIds")),
        Arguments.of("recipientIds", "[2,\"3\"]", invalid("recipientIds")),
        Arguments.of("recipientIds", "[2,null]", invalid("recipientIds")),
        Arguments.of("recipientIds", "[1.0]", invalid("recipientIds")),
        Arguments.of("recipientIds", ids(501), invalid("recipientIds")),
        Arguments.of(
            "recipientIds",
            "[" + String.join(",", java.util.Collections.nCopies(501, "2")) + "]",
            invalid("recipientIds")),
        Arguments.of("message", null, required("message")),
        Arguments.of("message", "null", required("message")),
        Arguments.of("message", "\"\"", required("message")),
        Arguments.of("message", "3", invalid("message")),
        Arguments.of("message", "\"" + "😀".repeat(501) + "\"", invalid("message")),
        Arguments.of("boardId", "0", invalid("boardId")),
        Arguments.of("boardId", "\"\"", invalid("boardId")),
        Arguments.of("boardId", "1.0", invalid("boardId")),
        Arguments.of("cardId", "\"5\"", invalid("cardId")),
        Arguments.of("cardId", "false", invalid("cardId")));
  }

  @ParameterizedTest(name = "{0} = {1}")
  @MethodSource("refused")
  @DisplayName("SC-NOTIF-015 champ absent ou invalide : message exact de NF10")
  void refusals(String field, String raw, String message) {
    assertThat(validate(with(field, raw)))
        .isEqualTo(new NotificationRequestedRules.Rejected(message));
  }

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(strings = {"[]", "[1]", "\"x\"", "1", "null", "true"})
  @DisplayName("SC-NOTIF-015 corps qui n'est pas un objet : JSON invalide.")
  void notAnObject(String json) {
    assertThat(validate(json)).isEqualTo(new NotificationRequestedRules.Rejected("JSON invalide."));
  }

  @Test
  @DisplayName("SC-NOTIF-015 500 destinataires et 500 points de code multioctets acceptés")
  void bounds() {
    assertThat(validate(with("recipientIds", ids(500))))
        .isInstanceOf(NotificationRequestedRules.Accepted.class);
    assertThat(validate(with("message", "\"" + "😀".repeat(500) + "\"")))
        .isInstanceOf(NotificationRequestedRules.Accepted.class);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-015 la première erreur l'emporte : présences avant validités, dans l'ordre"
          + " eventId, type, actorId, recipientIds, message, boardId, cardId")
  void order() {
    assertThat(validate("{}"))
        .isEqualTo(new NotificationRequestedRules.Rejected(required("eventId")));
    assertThat(validate("{\"eventId\":\"x\",\"type\":\"y\",\"actorId\":0,\"recipientIds\":0}"))
        .as("présence de message avant validité d'eventId")
        .isEqualTo(new NotificationRequestedRules.Rejected(required("message")));
    assertThat(
            validate(
                "{\"eventId\":\"x\",\"type\":\"y\",\"actorId\":0,\"recipientIds\":0,"
                    + "\"message\":1,\"boardId\":0}"))
        .isEqualTo(new NotificationRequestedRules.Rejected(invalid("eventId")));
    assertThat(
            validate(
                "{\"eventId\":\""
                    + ID
                    + "\",\"type\":\"card_due\",\"actorId\":null,"
                    + "\"recipientIds\":[1],\"message\":\"m\",\"boardId\":0,\"cardId\":0}"))
        .isEqualTo(new NotificationRequestedRules.Rejected(invalid("boardId")));
    assertThat(INTENTIONAL_DIVERGENCES).hasSize(1);
  }
}
