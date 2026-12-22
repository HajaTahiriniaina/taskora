package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.MARKER;
import static com.taskora.notification.compat.NotifCompatStack.WEB;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-NOTIF-020 (critique), passe « T2 basculée » ({@code
 * NOTIFICATION_T2_UPSTREAM=notification:8080}, marqueur de routage actif). L'état de T1 est lu sur
 * la pile : ses routes doivent toutes aller au même amont. {@code POST /api/push/test} n'est appelé
 * qu'avec un endpoint inconnu : aucun envoi.
 */
@Tag("compat")
class NotificationRoutingT2CompatTest {
  private static Account bob;

  @BeforeAll
  static void account() {
    bob = NotifCompatStack.register("Routage T2");
  }

  private static Response via(String method, String path) {
    return as(WEB, bob).header("Host", NotifCompatStack.HOST).request(method, path);
  }

  static Stream<Arguments> t2Routes() {
    return Stream.of(
        Arguments.of("GET", "/api/push"),
        Arguments.of("POST", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/devices/999999"),
        Arguments.of("POST", "/api/push/test"),
        Arguments.of("DELETE", "/api/push/devices/abc"),
        Arguments.of("HEAD", "/api/push"),
        Arguments.of("PUT", "/api/push"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("t2Routes")
  @DisplayName("SC-NOTIF-020 les routes de la tranche T2 portent X-Taskora-Backend: notification")
  void t2RoutesAreServedByNotification(String method, String path) {
    assertThat(via(method, path).getHeader(MARKER))
        .as("%s %s", method, path)
        .isEqualTo("notification");
  }

  static Stream<Arguments> neighbours() {
    return Stream.of(
        Arguments.of("GET", "/api/pushX"),
        Arguments.of("GET", "/api/notificationsX"),
        Arguments.of("GET", "/api/boards"),
        Arguments.of("GET", "/api/cards/999999"),
        Arguments.of("GET", "/api/attachments/999999/content"),
        Arguments.of("GET", "/api/auth/me"),
        Arguments.of("GET", "/api/uploads"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("neighbours")
  @DisplayName("SC-NOTIF-020 /api/pushX, board, attachment et identity gardent leur amont")
  void neighboursKeepTheirUpstream(String method, String path) {
    Response r = via(method, path);
    assertThat(r.getHeader(MARKER)).as("%s %s", method, path).isNotEqualTo("notification");
    assertThat(r.statusCode()).as("%s %s", method, path).isNotEqualTo(502);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-020 les routes de T1 suivent NOTIFICATION_T1_UPSTREAM : toutes au même amont")
  void t1RoutesFollowTheirOwnUpstream() {
    String reference = String.valueOf(via("GET", "/api/notifications").getHeader(MARKER));
    for (String[] route :
        new String[][] {
          {"GET", "/api/notifications/unread-count"},
          {"POST", "/api/notifications/read-all"},
          {"POST", "/api/notifications/999999/read"},
          {"DELETE", "/api/notifications/999999"}
        }) {
      assertThat(String.valueOf(via(route[0], route[1]).getHeader(MARKER)))
          .as("%s %s", route[0], route[1])
          .isEqualTo(reference);
    }
  }

  @Test
  @DisplayName("SC-NOTIF-020 POST /internal/notifications : 404 sur l'écoute 80, sans marqueur")
  void internalIsNotExposedOnPublicListener() {
    Response web =
        as(WEB, null).contentType("application/json").body("{}").post("/internal/notifications");
    assertThat(web.statusCode()).isEqualTo(404);
    assertThat(web.getHeader(MARKER)).isNotEqualTo("notification");
  }
}
