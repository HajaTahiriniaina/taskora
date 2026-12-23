package com.taskora.notification.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.SqlInstrumentation;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Authentification et ordre des contrôles sous {@code /api/push} (N-ADR-12, contrat {@code
 * x-tranches.T2.order}) : 404 de chemin et 405 avant l'authentification, 401 Lexik avant le corps
 * et l'identifiant, 301 de barre finale après l'authentification.
 */
class PushAuthIT extends PushConfiguredTestBase {

  private static void assertAuthError(Response r, String message) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(401);
    assertThat(JSON.readTree(r.asString()))
        .isEqualTo(JSON.valueToTree(Map.of("code", 401, "message", message)));
    assertThat(r.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.getHeader("X-Taskora-Backend")).isEqualTo("notification");
  }

  static Stream<Arguments> fiveRoutes() {
    return Stream.of(
        Arguments.of("GET", "/api/push"),
        Arguments.of("POST", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/devices/1"),
        Arguments.of("POST", "/api/push/test"));
  }

  private void onRoute(String method, String path, RequestSpecification spec, String message) {
    SqlInstrumentation.reset();
    assertAuthError(spec.request(method, path), message);
    assertThat(pushStatements()).isEmpty();
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName(
      "SC-PUSH-008 sans jeton : 401 « JWT Token not found » sur chacune des 5 routes, sans SQL")
  void anonymous(String method, String path) {
    SqlInstrumentation.reset();
    assertAuthError(http().request(method, path), "JWT Token not found");
    assertThat(SqlInstrumentation.statements()).isEmpty();
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName("SC-PUSH-008 Basic : 401 « JWT Token not found » sur chacune des 5 routes")
  void basic(String method, String path) {
    onRoute(
        method, path, http().header("Authorization", "Basic YWxpY2U6eA=="), "JWT Token not found");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName("SC-PUSH-008 « Bearer » vide : 401 « JWT Token not found » sur chacune des 5 routes")
  void emptyBearer(String method, String path) {
    onRoute(method, path, http().header("Authorization", "Bearer "), "JWT Token not found");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName("SC-PUSH-008 signature altérée : 401 « Invalid JWT Token » sur chacune des 5 routes")
  void tampered(String method, String path) {
    onRoute(
        method,
        path,
        http().header("Authorization", "Bearer " + Jwt.tampered(NotifData.email(BOB))),
        "Invalid JWT Token");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName("SC-PUSH-008 jeton signé par une autre clé : 401 « Invalid JWT Token »")
  void otherKey(String method, String path) {
    onRoute(
        method,
        path,
        http().header("Authorization", "Bearer " + Jwt.signedByOtherKey(NotifData.email(BOB))),
        "Invalid JWT Token");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName("SC-PUSH-008 jeton expiré : 401 « Expired JWT Token » sur chacune des 5 routes")
  void expired(String method, String path) {
    onRoute(
        method,
        path,
        http().header("Authorization", "Bearer " + Jwt.expired(NotifData.email(BOB))),
        "Expired JWT Token");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName(
      "SC-PUSH-008 compte supprimé : 401 « Invalid credentials. » sur chacune des 5 routes")
  void deletedAccount(String method, String path) {
    NotifData.user(9605, "Zoe");
    String token = NotifData.token(9605);
    NotifData.exec("DELETE FROM taskora.`user` WHERE id = 9605");
    onRoute(
        method, path, http().header("Authorization", "Bearer " + token), "Invalid credentials.");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("bodyRoutes")
  @DisplayName("SC-PUSH-008 le 401 précède la lecture du corps : JSON invalide sans jeton → 401")
  void authenticationBeforeBody(String method, String path) {
    assertAuthError(
        http().contentType("application/json").body("{pas du json").request(method, path),
        "JWT Token not found");
  }

  static Stream<Arguments> bodyRoutes() {
    return Stream.of(
        Arguments.of("POST", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("POST", "/api/push/test"));
  }

  @ParameterizedTest(name = "id {0}")
  @ValueSource(strings = {"0", "06", "2147483648", "99999999999"})
  @DisplayName("SC-PUSH-008 le 401 précède le contrôle de l'identifiant \\d+ non canonique")
  void authenticationBeforeIdentifier(String id) {
    assertAuthError(http().delete(DEVICES + id), "JWT Token not found");
    assertError(remove(BOB, id), 404, DEVICE_NOT_FOUND);
  }

  static Stream<Arguments> methodsNotServed() {
    return Stream.of(
        Arguments.of("PUT", "/api/push", "GET"),
        Arguments.of("POST", "/api/push", "GET"),
        Arguments.of("DELETE", "/api/push", "GET"),
        Arguments.of("GET", "/api/push/subscriptions", "(POST, DELETE|DELETE, POST)"),
        Arguments.of("PUT", "/api/push/subscriptions", "(POST, DELETE|DELETE, POST)"),
        Arguments.of("GET", "/api/push/test", "POST"),
        Arguments.of("DELETE", "/api/push/test", "POST"),
        Arguments.of("GET", "/api/push/devices/1", "DELETE"),
        Arguments.of("POST", "/api/push/devices/1", "DELETE"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("methodsNotServed")
  @DisplayName(
      "SC-NOTIF-024 méthode non servie : 405 avant l'authentification, corps de Symfony, sans en-tête"
          + " Allow")
  void methodNotAllowed(String method, String path, String allow) {
    for (Response r : List.of(http().request(method, path), as(BOB).request(method, path))) {
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(405);
      var body = JSON.readTree(r.asString());
      assertThat(body.size()).isEqualTo(1);
      assertThat(body.get("error").asString())
          .matches(
              "No route found for \""
                  + method
                  + " http://"
                  + HOST
                  + path
                  + "\": Method Not Allowed \\(Allow: "
                  + allow
                  + "\\)");
      assertThat(r.getHeader("Allow")).isNull();
      assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
      assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
      assertThat(r.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    }
  }

  @Test
  @DisplayName("SC-PUSH-001 HEAD /api/push suit GET : 200 sans corps avec jeton, 401 sans")
  void headFollowsGet() {
    Response ok = as(BOB).head(PUSH);
    assertThat(ok.statusCode()).isEqualTo(200);
    assertThat(ok.asString()).isEmpty();
    assertThat(ok.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(http().head(PUSH).statusCode()).isEqualTo(401);
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("unknownPaths")
  @DisplayName(
      "SC-NOTIF-024 (N-DV-10) chemin hors des 4 gabarits : 404 « Ressource introuvable. » sans jeton"
          + " et avec, sans SQL sans jeton")
  void unknownPath(String method, String path) {
    SqlInstrumentation.reset();
    Response anonymous = http().request(method, path);
    assertThat(SqlInstrumentation.statements()).isEmpty();
    assertError(anonymous, 404, "Ressource introuvable.");
    assertThat(anonymous.getHeader("WWW-Authenticate")).isNull();
    assertError(as(BOB).request(method, path), 404, "Ressource introuvable.");
  }

  static Stream<Arguments> unknownPaths() {
    return Stream.of(
        Arguments.of("GET", "/api/push/zz"),
        Arguments.of("POST", "/api/push/zz"),
        Arguments.of("DELETE", "/api/push/devices/1/x"),
        Arguments.of("GET", "/api/push/devices/abc/x"),
        Arguments.of("POST", "/api/push/test/x"),
        Arguments.of("DELETE", "/api/push/subscriptions/1"));
  }

  @Test
  @DisplayName("SC-NOTIF-024 GET /api/push/ sans jeton : 401 (le pare-feu précède la redirection)")
  void trailingSlashAnonymous() {
    assertAuthError(http().get(PUSH + "/"), "JWT Token not found");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"GET", "HEAD"})
  @DisplayName("SC-NOTIF-024 GET et HEAD /api/push/ avec jeton : 301 vers /api/push")
  void trailingSlashAuthenticated(String method) {
    Response r = as(BOB).request(method, PUSH + "/");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(301);
    assertThat(r.getHeader("Location")).isEqualTo("http://" + HOST + PUSH);
  }

  @Test
  @DisplayName("SC-NOTIF-024 les routes de T1 restent servies à côté de T2")
  void t1Unchanged() {
    assertPushIsServed();
    assertThat(as(BOB).get("/api/notifications").statusCode()).isEqualTo(200);
    assertAuthError(http().get("/api/notifications"), "JWT Token not found");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-020 T2 servie, /internal/notifications 401 sans secret (avec ou sans JWT) et"
          + " /api/pushX non servie")
  void internalStillNotServed() {
    assertPushIsServed();
    assertError(as(BOB).post("/internal/notifications"), 401, "Accès interne refusé.");
    assertError(http().post("/internal/notifications"), 401, "Accès interne refusé.");
    assertThat(as(BOB).get("/api/pushX").statusCode()).isEqualTo(404);
  }
}
