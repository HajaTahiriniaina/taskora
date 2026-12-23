package com.taskora.notification.compat;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * SC-NOTIF-008 (critique) — aucune route basculée en T0, avec {@code
 * NOTIFICATION_ROUTING_MARKER=on} sur notification-service. Exécuté par Manuel et la CI sur une
 * pile jetable ; les vérifications de {@code taskora-upstream} sont faites dans le job (backend.md
 * NT3 point 6).
 */
@Tag("compat")
class NotificationRoutingCompatTest {
  private static final String SYMFONY =
      System.getProperty("compat.symfony.url", "http://localhost:8081");
  private static final String WEB = System.getProperty("compat.web.url", "http://localhost:8080");
  private static final String CLAIM =
      System.getProperty("compat.claim.url", "http://localhost:8088");
  private static final String NOTIFICATION =
      System.getProperty("compat.notification.url", "http://localhost:8085");
  private static final String MARKER = "X-Taskora-Backend";

  private static String token;

  private static RequestSpecification as(String base, String jwt) {
    RequestSpecification spec =
        given().baseUri(base).urlEncodingEnabled(false).redirects().follow(false);
    return jwt == null ? spec : spec.header("Authorization", "Bearer " + jwt);
  }

  @BeforeAll
  static void account() {
    String body =
        "{\"name\":\"Routage notif\",\"email\":\"notif-compat-"
            + UUID.randomUUID()
            + "@exemple.test\",\"password\":\"motdepasse-compat-"
            + UUID.randomUUID()
            + "\"}";
    Response r =
        as(SYMFONY, null).contentType("application/json").body(body).post("/api/auth/register");
    assertThat(r.statusCode()).as("inscription : %s", r.asString()).isEqualTo(201);
    token = JsonMapper.builder().build().readTree(r.asString()).get("token").asString();
  }

  private static boolean isJson(Response r) {
    return String.valueOf(r.getContentType()).startsWith("application/json");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-008 t0AllOnSymfony : les 10 routes publiques servies par Symfony, limites"
          + " comprises")
  void t0AllOnSymfony() {
    List<String[]> routes =
        List.of(
            new String[] {"GET", "/api/notifications"},
            new String[] {"GET", "/api/notifications/unread-count"},
            new String[] {"POST", "/api/notifications/read-all"},
            new String[] {"POST", "/api/notifications/999999/read"},
            new String[] {"DELETE", "/api/notifications/999999"},
            new String[] {"GET", "/api/push"},
            new String[] {"POST", "/api/push/subscriptions"},
            new String[] {"DELETE", "/api/push/subscriptions"},
            new String[] {"DELETE", "/api/push/devices/999999"},
            new String[] {"POST", "/api/push/test"},
            new String[] {"POST", "/api/notifications/abc/read"},
            new String[] {"POST", "/api/notifications/1%2F2/read"},
            new String[] {"GET", "/api/notificationsX"});
    for (String[] route : routes) {
      Response r = as(WEB, token).request(route[0], route[1]);
      assertThat(r.getHeader(MARKER)).as("%s %s", route[0], route[1]).isNull();
      assertThat(r.statusCode()).as("%s %s", route[0], route[1]).isLessThan(500);
      assertThat(isJson(r) || r.statusCode() == 204)
          .as("%s %s servi par l'application", route[0], route[1])
          .isTrue();
    }
    assertThat(as(WEB, token).get("/api/notifications").statusCode()).isEqualTo(200);
    assertThat(as(WEB, token).get("/api/push").statusCode()).isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-008 POST /internal/notifications : 404 JSON sur l'écoute 80 ; 401 de l'amont T3 sur"
          + " 8088, marqueur selon l'amont")
  void internalNotExposed() {
    Response web =
        as(WEB, null).contentType("application/json").body("{}").post("/internal/notifications");
    assertThat(web.statusCode()).isEqualTo(404);
    assertThat(isJson(web)).as("404 JSON sur l'écoute 80").isTrue();
    assertThat(web.getHeader(MARKER)).isNull();
    Response claim =
        as(CLAIM, null).contentType("application/json").body("{}").post("/internal/notifications");
    assertThat(claim.statusCode()).isEqualTo(401);
    assertThat(JsonMapper.builder().build().readTree(claim.asString()))
        .isEqualTo(JsonMapper.builder().build().readTree("{\"error\":\"Accès interne refusé.\"}"));
    assertThat(isJson(claim)).isTrue();
    String upstream = System.getProperty("compat.notification.t3", "api");
    assertThat(claim.getHeader(MARKER))
        .as("amont T3 = %s", upstream)
        .isEqualTo("notification".equals(upstream) ? "notification" : null);
  }

  @Test
  @DisplayName("SC-NOTIF-008 othersUnchanged : board, attachment et identity gardent leur amont")
  void othersUnchanged() {
    String[][] board = {
      {"t1", "GET", "/api/boards"},
      {"t2", "GET", "/api/cards/999999"},
      {"t3", "GET", "/api/labels/999999"},
      {"t4", "GET", "/api/cards/999999/comments"},
      {"t5", "DELETE", "/api/trash/cards/999999"}
    };
    for (String[] p : board) {
      String upstream = System.getProperty("compat.board." + p[0], "api");
      Response r = as(WEB, token).request(p[1], p[2]);
      assertThat(r.getHeader(MARKER))
          .as("%s %s (board %s = %s)", p[1], p[2], p[0], upstream)
          .isEqualTo("board".equals(upstream) ? "board" : null);
    }
    Response attachment = as(WEB, token).get("/api/attachments/999999/content");
    assertThat(attachment.getHeader(MARKER)).isNotEqualTo("notification");
    for (String path : List.of("/api/auth/me", "/api/uploads")) {
      Response r = as(WEB, token).get(path);
      assertThat(r.getHeader(MARKER)).as(path).isNotEqualTo("notification");
      assertThat(r.statusCode()).as(path).isLessThan(500);
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-008 notification-service en direct (marqueur on) : le marqueur est émis, la preuve"
          + " négative a donc un sens")
  void markerActiveOnDirectPort() {
    Response r = as(NOTIFICATION, null).get("/api/notifications");
    assertThat(r.getHeader(MARKER)).isEqualTo("notification");
  }
}
