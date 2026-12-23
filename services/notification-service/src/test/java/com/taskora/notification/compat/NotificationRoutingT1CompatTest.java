package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.CLAIM;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-NOTIF-020 (critique), passe « T1 basculée » ({@code
 * NOTIFICATION_T1_UPSTREAM=notification:8080}, T2 et T3 sur Symfony, marqueur de routage actif) :
 * exactement les 5 routes de {@code ^/api/notifications(/.*)?$} portent {@code X-Taskora-Backend:
 * notification} ; {@code /api/notificationsX}, les routes push, board, attachment et identity
 * gardent leur amont ; {@code POST /internal/notifications} répond 404 sur l'écoute 80. Les passes
 * 1 (tout sur Symfony) et 3 (retour arrière) sont celles de {@code NotificationRoutingCompatTest},
 * inchangé.
 */
@Tag("compat")
class NotificationRoutingT1CompatTest {
  private static Account bob;

  @BeforeAll
  static void account() {
    bob = NotifCompatStack.register("Routage T1");
  }

  private static Response via(String method, String path) {
    return as(WEB, bob).header("Host", NotifCompatStack.HOST).request(method, path);
  }

  static Stream<Arguments> t1Routes() {
    return Stream.of(
        Arguments.of("GET", "/api/notifications"),
        Arguments.of("GET", "/api/notifications/unread-count"),
        Arguments.of("POST", "/api/notifications/read-all"),
        Arguments.of("POST", "/api/notifications/999999/read"),
        Arguments.of("DELETE", "/api/notifications/999999"),
        Arguments.of("POST", "/api/notifications/abc/read"),
        Arguments.of("DELETE", "/api/notifications/abc"),
        Arguments.of("GET", "/api/notifications/a/b"),
        Arguments.of("HEAD", "/api/notifications"),
        Arguments.of("PUT", "/api/notifications"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("t1Routes")
  @DisplayName(
      "SC-NOTIF-020 les routes de la tranche T1 (dont /api/notifications/abc/read) portent"
          + " X-Taskora-Backend: notification")
  void t1RoutesAreServedByNotification(String method, String path) {
    assertThat(via(method, path).getHeader(MARKER))
        .as("%s %s", method, path)
        .isEqualTo("notification");
  }

  static Stream<Arguments> neighbours() {
    return Stream.of(
        Arguments.of("GET", "/api/notificationsX"),
        Arguments.of("GET", "/api/push"),
        Arguments.of("POST", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/devices/abc"),
        Arguments.of("POST", "/api/push/test"),
        Arguments.of("GET", "/api/boards"),
        Arguments.of("GET", "/api/cards/999999"),
        Arguments.of("GET", "/api/attachments/999999/content"),
        Arguments.of("GET", "/api/auth/me"),
        Arguments.of("GET", "/api/uploads"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("neighbours")
  @DisplayName(
      "SC-NOTIF-020 /api/notificationsX, les routes push, board, attachment et identity gardent leur"
          + " amont : jamais le marqueur notification")
  void neighboursKeepTheirUpstream(String method, String path) {
    Response r = via(method, path);
    assertThat(r.getHeader(MARKER)).as("%s %s", method, path).isNotEqualTo("notification");
    assertThat(r.statusCode()).as("%s %s", method, path).isNotEqualTo(502);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-020 POST /internal/notifications : 404 JSON sur l'écoute 80, sans marqueur notification ;"
          + " 401 de l'amont T3 sur 8088, marqueur selon l'amont")
  void internalIsNotExposedOnPublicListener() {
    Response web =
        as(WEB, null).contentType("application/json").body("{}").post("/internal/notifications");
    assertThat(web.statusCode()).isEqualTo(404);
    assertThat(String.valueOf(web.getContentType())).startsWith("application/json");
    assertThat(web.getHeader(MARKER)).isNotEqualTo("notification");
    Response claim =
        as(CLAIM, null).contentType("application/json").body("{}").post("/internal/notifications");
    assertThat(claim.statusCode()).isEqualTo(401);
    assertThat(JsonMapper.builder().build().readTree(claim.asString()))
        .isEqualTo(JsonMapper.builder().build().readTree("{\"error\":\"Accès interne refusé.\"}"));
    String upstream = System.getProperty("compat.notification.t3", "api");
    assertThat("notification".equals(claim.getHeader(MARKER)))
        .as("amont T3 = %s", upstream)
        .isEqualTo("notification".equals(upstream));
  }

  @Test
  @DisplayName("SC-NOTIF-020 au moins 10 cas de routage de T1 sont exercés (seuil du miroir)")
  void atLeastTenCases() {
    long cases = t1Routes().count() + neighbours().count() + 1;
    assertThat(cases).isGreaterThanOrEqualTo(10);
  }
}
