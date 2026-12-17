package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationWebTestBase;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * Cas limites de T1 ajoutés après la revue du 16/12/2026 (accord BackAli, N-ADR-11 point 5) : corps
 * de formulaire mal encodé (M1) et 301 de barre finale ({@code x-tranches.T1.order} point 1).
 */
class NotificationEdgeCasesIT extends NotificationWebTestBase {
  private static final int OWN = NotifData.BASE + 1;
  private static final String ROOT = "/api/notifications";
  private static final String ONE = ROOT + "/" + OWN;
  private static final String READ = ONE + "/read";
  private static final String READ_ALL = ROOT + "/read-all";

  @BeforeEach
  void world() {
    NotifData.world();
    NotifData.simple(OWN, NotifData.BOB, false, NotifData.STAMP);
  }

  private static RequestSpecification malformedForm(RequestSpecification spec) {
    return spec.contentType("application/x-www-form-urlencoded").body("a=%zz");
  }

  private static void assertTokenNotFound(Response r) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(401);
    assertThat(json(r))
        .isEqualTo(JSON.valueToTree(Map.of("code", 401, "message", "JWT Token not found")));
    assertThat(r.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({
    "DELETE, /api/notifications/90001",
    "POST, /api/notifications/90001/read",
    "POST, /api/notifications/read-all"
  })
  @DisplayName(
      "SC-NOTIF-022 corps de formulaire mal encodé, sans jeton : 401 Lexik « JWT Token not found »,"
          + " rien n'est écrit")
  void malformedFormWithoutToken(String method, String path) {
    assertTokenNotFound(malformedForm(http()).request(method, path));
    assertThat(NotifData.rows(NotifData.BOB)).isEqualTo(1);
    assertThat(NotifData.unread(NotifData.BOB)).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-NOTIF-022 DELETE de sa notification, corps de formulaire mal encodé : 204")
  void malformedFormOnDelete() {
    Response r = malformedForm(as(NotifData.BOB)).delete(ONE);
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(204);
    assertThat(r.asString()).isEmpty();
    assertThat(NotifData.rows(NotifData.BOB)).isZero();
  }

  @Test
  @DisplayName("SC-NOTIF-022 POST …/{id}/read, corps de formulaire mal encodé : 200 read:true")
  void malformedFormOnMarkRead() {
    JsonNode body = jsonOk(malformedForm(as(NotifData.BOB)).post(READ));
    assertThat(body.get("id").asInt()).isEqualTo(OWN);
    assertThat(body.get("read").asBoolean()).isTrue();
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
  }

  @Test
  @DisplayName("SC-NOTIF-022 POST /read-all, corps de formulaire mal encodé : 200 {unread:0}")
  void malformedFormOnMarkAllRead() {
    JsonNode body = jsonOk(malformedForm(as(NotifData.BOB)).post(READ_ALL));
    assertThat(body.get("unread").asInt()).isZero();
    assertThat(NotifData.unread(NotifData.BOB)).isZero();
  }

  @ParameterizedTest(name = "GET {0}")
  @CsvSource({
    "/api/notifications/, /api/notifications",
    "/api/notifications/unread-count/, /api/notifications/unread-count",
    "/api/notifications/?a=1&b=2, /api/notifications?a=1&b=2",
    "/api/notifications/unread-count/?a=1&b=2, /api/notifications/unread-count?a=1&b=2",
    "/api/notifications///, /api/notifications",
    "/api/notifications/unread-count///, /api/notifications/unread-count"
  })
  @DisplayName(
      "SC-NOTIF-021 GET avec barre finale et jeton valide : 301 vers le chemin sans barre, requête"
          + " conservée, réponse HTML sans Cache-Control")
  void trailingSlashRedirects(String target, String location) {
    Response r = get(NotifData.BOB, target);
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(301);
    assertThat(r.getHeader("Location")).isEqualTo("http://" + HOST + location);
    assertThat(r.getHeader("Content-Type"))
        .isNotNull()
        .isEqualToIgnoringWhitespace("text/html; charset=utf-8");
    assertThat(r.getHeaders().getValues("Cache-Control")).isEmpty();
    assertThat(r.asString()).contains("Redirecting to");
  }

  @ParameterizedTest(name = "HEAD {0}")
  @CsvSource({
    "/api/notifications/, /api/notifications",
    "/api/notifications/unread-count/, /api/notifications/unread-count"
  })
  @DisplayName("SC-NOTIF-021 HEAD avec barre finale et jeton valide : 301, corps vide")
  void trailingSlashHead(String target, String location) {
    Response r = as(NotifData.BOB).head(target);
    assertThat(r.statusCode()).isEqualTo(301);
    assertThat(r.getHeader("Location")).isEqualTo("http://" + HOST + location);
    assertThat(r.asByteArray()).isEmpty();
  }

  @ParameterizedTest(name = "GET {0}")
  @ValueSource(
      strings = {
        "/api/notifications/",
        "/api/notifications/unread-count/",
        "/api/notifications/?a=1&b=2",
        "/api/notifications///"
      })
  @DisplayName("SC-NOTIF-021 barre finale sans jeton : 401 Lexik, pas de redirection")
  void trailingSlashWithoutToken(String target) {
    Response r = http().get(target);
    assertTokenNotFound(r);
    assertThat(r.getHeader("Location")).isNull();
  }

  @ParameterizedTest(name = "{0} {1}")
  @CsvSource({"POST, /api/notifications/", "DELETE, /api/notifications/5/"})
  @DisplayName(
      "SC-NOTIF-021 barre finale hors GET/HEAD d'un gabarit servi en GET : 404 « Ressource"
          + " introuvable. », avec ou sans jeton")
  void trailingSlashOtherMethods(String method, String path) {
    for (RequestSpecification spec : new RequestSpecification[] {http(), as(NotifData.BOB)}) {
      Response r = spec.request(method, path);
      assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(404);
      assertThat(r.asString()).isEqualTo(NOT_FOUND);
      assertThat(r.getHeader("Location")).isNull();
    }
  }
}
