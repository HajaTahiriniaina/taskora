package com.taskora.notification.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationWebTestBase;
import com.taskora.notification.support.SqlInstrumentation;
import io.restassured.response.Response;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * Authentification et ordre des contrôles sous {@code /api/notifications} (N-ADR-11 points 1 et 2,
 * contrat {@code x-tranches.T1.order}) : 401 Lexik identique à board-service (avec {@code
 * WWW-Authenticate: Bearer}), avant le contrôle de l'identifiant ; chemin inconnu → 404 et méthode
 * non servie → 405 avant l'authentification ; jetons de Symfony et d'identity acceptés. Rouge tant
 * que le filtre JWT et les routes ne sont pas en place.
 */
class NotificationAuthIT extends NotificationWebTestBase {
  private static final String LIST = "/api/notifications";
  private static final List<String[]> FIVE_ROUTES =
      List.of(
          new String[] {"GET", "/api/notifications"},
          new String[] {"GET", "/api/notifications/unread-count"},
          new String[] {"POST", "/api/notifications/read-all"},
          new String[] {"POST", "/api/notifications/90001/read"},
          new String[] {"DELETE", "/api/notifications/90001"});

  @BeforeEach
  void world() {
    NotifData.world();
    NotifData.simple(NotifData.BASE + 1, NotifData.BOB, false, "2026-12-01 10:00:00");
  }

  private static void assertAuthError(Response r, String message) {
    assertThat(r.statusCode()).as("statut ; corps = %s", r.asString()).isEqualTo(401);
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("code", 401);
    expected.put("message", message);
    assertThat(JSON.readTree(r.asString())).isEqualTo(JSON.valueToTree(expected));
    assertThat(r.getHeader("WWW-Authenticate")).isEqualTo("Bearer");
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
    assertThat(r.getHeader("X-Taskora-Backend")).isEqualTo("notification");
  }

  private static void assertUniformNotFound(Response r, String what) {
    assertThat(r.statusCode()).as(what).isEqualTo(404);
    assertThat(r.asString()).as(what).isEqualTo(NOT_FOUND);
    assertThat(r.getHeader("Content-Type")).as(what).isEqualTo("application/json");
    assertThat(r.getHeader("WWW-Authenticate")).as(what).isNull();
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("fiveRoutes")
  @DisplayName(
      "SC-NOTIF-001 sans en-tête Authorization : 401 « JWT Token not found » sur chacune des 5"
          + " routes, sans aucune requête SQL")
  void anonymousOnEveryRoute(String method, String path) {
    SqlInstrumentation.reset();
    assertAuthError(http().request(method, path), "JWT Token not found");
    assertThat(SqlInstrumentation.statements()).isEmpty();
  }

  static Stream<Arguments> fiveRoutes() {
    return FIVE_ROUTES.stream().map(r -> Arguments.of(r[0], r[1]));
  }

  @ParameterizedTest(name = "Authorization: \"{0}\"")
  @ValueSource(strings = {"", "Bearer", "Bearer ", "Basic YWxpY2U6eA==", "Token abc", "Bearer a b"})
  @DisplayName("SC-NOTIF-022 en-tête absent ou mal formé : 401 « JWT Token not found »")
  void notFound(String header) {
    assertAuthError(http().header("Authorization", header).get(LIST), "JWT Token not found");
  }

  static Stream<Arguments> rejectedTokens() {
    return Stream.of(
        Arguments.of(
            "expiré",
            (Supplier<String>) () -> Jwt.expired(NotifData.email(NotifData.BOB)),
            "Expired JWT Token"),
        Arguments.of(
            "signature altérée",
            (Supplier<String>) () -> Jwt.tampered(NotifData.email(NotifData.BOB)),
            "Invalid JWT Token"),
        Arguments.of(
            "autre clé",
            (Supplier<String>) () -> Jwt.signedByOtherKey(NotifData.email(NotifData.BOB)),
            "Invalid JWT Token"),
        Arguments.of(
            "alg none",
            (Supplier<String>) () -> Jwt.algNone(NotifData.email(NotifData.BOB)),
            "Invalid JWT Token"),
        Arguments.of("charabia", (Supplier<String>) () -> "pas.un.jeton", "Invalid JWT Token"),
        Arguments.of("sans point", (Supplier<String>) () -> "abc", "Invalid JWT Token"));
  }

  @ParameterizedTest(name = "{0} → {2}")
  @MethodSource("rejectedTokens")
  @DisplayName(
      "SC-NOTIF-022 jeton refusé : 401 Lexik exact + WWW-Authenticate: Bearer, sans aucune requête SQL")
  void rejected(String label, Supplier<String> token, String message) {
    SqlInstrumentation.reset();
    assertAuthError(http().header("Authorization", "Bearer " + token.get()).get(LIST), message);
    assertThat(SqlInstrumentation.statements()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-022 compte inconnu (jeton valide) : 401 « Invalid credentials. »")
  void unknownAccount() {
    assertAuthError(
        http().header("Authorization", "Bearer " + Jwt.unknownUser()).get(LIST),
        "Invalid credentials.");
  }

  @Test
  @DisplayName("SC-NOTIF-022 uid et username incohérents : 401 « Invalid JWT Token »")
  void inconsistentClaims() {
    String token = Jwt.identity(NotifData.email(NotifData.CARLA), NotifData.BOB);
    assertAuthError(
        http().header("Authorization", "Bearer " + token).get(LIST), "Invalid JWT Token");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 compte supprimé entre deux requêtes : 401 « Invalid credentials. » dès la suivante")
  void accountRemovedBetweenRequests() {
    NotifData.user(9605, "Zoe");
    String token = NotifData.token(9605);
    assertThat(http().header("Authorization", "Bearer " + token).get(LIST).statusCode())
        .isEqualTo(200);
    NotifData.exec("DELETE FROM taskora.`user` WHERE id = 9605");
    assertAuthError(
        http().header("Authorization", "Bearer " + token).get(LIST), "Invalid credentials.");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 jeton émis par Symfony (sans uid) et par identity (uid) : acceptés, même réponse")
  void bothIssuersAccepted() {
    Response symfony =
        http().header("Authorization", "Bearer " + NotifData.token(NotifData.BOB)).get(LIST);
    Response identity =
        http()
            .header(
                "Authorization",
                "Bearer " + Jwt.identity(NotifData.email(NotifData.BOB), NotifData.BOB))
            .get(LIST);
    assertThat(symfony.statusCode()).isEqualTo(200);
    assertThat(identity.statusCode()).isEqualTo(200);
    assertThat(json(identity)).isEqualTo(json(symfony));
    assertThat(json(symfony).get("unread").asInt()).isEqualTo(1);
  }

  @Test
  @DisplayName("SC-NOTIF-022 préfixe « bearer » insensible à la casse (strcasecmp Lexik)")
  void lowercasePrefix() {
    assertAuthError(http().header("Authorization", "bearer x").get(LIST), "Invalid JWT Token");
    assertThat(
            http()
                .header("Authorization", "bearer " + NotifData.token(NotifData.BOB))
                .get(LIST)
                .statusCode())
        .isEqualTo(200);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-022 le 401 précède le contrôle de l'identifiant : « abc », 0, 06 et > 2147483647"
          + " sans jeton ou avec un jeton expiré donnent 401, jamais 404")
  void authenticationBeforeIdentifier() {
    String expired = Jwt.expired(NotifData.email(NotifData.BOB));
    for (String id : List.of("abc", "0", "06", "%206", "99999999999", "-1")) {
      assertAuthError(http().post("/api/notifications/" + id + "/read"), "JWT Token not found");
      assertAuthError(http().delete("/api/notifications/" + id), "JWT Token not found");
      assertAuthError(
          http()
              .header("Authorization", "Bearer " + expired)
              .post("/api/notifications/" + id + "/read"),
          "Expired JWT Token");
    }
  }

  static Stream<Arguments> unknownPaths() {
    return Stream.of(
        Arguments.of("GET", "/api/notifications/a/b"),
        Arguments.of("POST", "/api/notifications/5/read/x"),
        Arguments.of("DELETE", "/api/notifications/5/read/x"),
        Arguments.of("GET", "/api/notifications/unread-count/x"),
        Arguments.of("POST", "/api/notifications/read-all/x"),
        Arguments.of("GET", "/api/notifications/5/other"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("unknownPaths")
  @DisplayName(
      "SC-NOTIF-022 (N-DV-10) chemin hors des 5 gabarits : 404 « Ressource introuvable. » sans"
          + " authentification, et de même avec un jeton valide")
  void unknownPathIsNotFoundBeforeAuthentication(String method, String path) {
    SqlInstrumentation.reset();
    Response anonymous = http().request(method, path);
    assertUniformNotFound(anonymous, method + " " + path + " sans jeton");
    assertThat(SqlInstrumentation.statements()).isEmpty();
    Response authenticated = as(NotifData.BOB).request(method, path);
    assertUniformNotFound(authenticated, method + " " + path + " avec jeton");
    assertThat(authenticated.getHeader("X-Taskora-Backend")).isEqualTo("notification");
  }

  static Stream<Arguments> methodsNotServed() {
    return Stream.of(
        Arguments.of("PUT", "/api/notifications", "GET"),
        Arguments.of("POST", "/api/notifications", "GET"),
        Arguments.of("DELETE", "/api/notifications", "GET"),
        Arguments.of("POST", "/api/notifications/unread-count", "GET, DELETE"),
        Arguments.of("GET", "/api/notifications/5/read", "POST"),
        Arguments.of("PUT", "/api/notifications/5/read", "POST"),
        Arguments.of("GET", "/api/notifications/5", "DELETE"),
        Arguments.of("PUT", "/api/notifications/5", "DELETE"),
        Arguments.of("POST", "/api/notifications/5", "DELETE"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("methodsNotServed")
  @DisplayName(
      "SC-NOTIF-021 méthode non servie d'un gabarit connu : 405 avant l'authentification, corps de"
          + " Symfony « No route found for … Method Not Allowed (Allow: …) », sans en-tête Allow")
  void methodNotAllowedBeforeAuthentication(String method, String path, String allow) {
    String expected =
        "No route found for \""
            + method
            + " http://"
            + HOST
            + path
            + "\": Method Not Allowed (Allow: "
            + allow
            + ")";
    SqlInstrumentation.reset();
    for (Response r :
        List.of(http().request(method, path), as(NotifData.BOB).request(method, path))) {
      assertThat(r.statusCode()).as(r.asString()).isEqualTo(405);
      JsonNode body = json(r);
      assertThat(body.size()).isEqualTo(1);
      assertThat(body.get("error").asString()).isEqualTo(expected);
      assertThat(r.getHeader("Allow")).isNull();
      assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
      assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
      assertThat(r.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-021 GET /api/notifications/read-all : 405 (Allow : POST et DELETE de /{id}) avant"
          + " l'authentification")
  void getReadAllIsMethodNotAllowed() {
    Response r = http().get("/api/notifications/read-all");
    assertThat(r.statusCode()).isEqualTo(405);
    assertThat(json(r).get("error").asString())
        .matches(
            "No route found for \"GET http://"
                + HOST
                + "/api/notifications/read-all\": Method Not"
                + " Allowed \\(Allow: (POST, DELETE|DELETE, POST)\\)");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-001 HEAD /api/notifications suit GET : 200 sans corps avec jeton, 401 sans")
  void headFollowsGet() {
    Response ok = as(NotifData.BOB).head(LIST);
    assertThat(ok.statusCode()).isEqualTo(200);
    assertThat(ok.asString()).isEmpty();
    assertThat(http().head(LIST).statusCode()).isEqualTo(401);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-020 le marqueur X-Taskora-Backend: notification accompagne 200, 204, 401, 404 et 405")
  void markerOnEveryOutcome() {
    Response ok = as(NotifData.BOB).get(LIST);
    assertThat(ok.statusCode()).isEqualTo(200);
    assertThat(ok.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    Response noContent = as(NotifData.BOB).delete("/api/notifications/90001");
    assertThat(noContent.statusCode()).isEqualTo(204);
    assertThat(noContent.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    Response unauthorized = http().get(LIST);
    assertThat(unauthorized.statusCode()).isEqualTo(401);
    assertThat(unauthorized.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    Response notFound = as(NotifData.BOB).get("/api/notifications/zz/zz");
    assertThat(notFound.statusCode()).isEqualTo(404);
    assertThat(notFound.asString()).isEqualTo(NOT_FOUND);
    assertThat(notFound.getHeader("X-Taskora-Backend")).isEqualTo("notification");
    Response notAllowed = as(NotifData.BOB).put(LIST);
    assertThat(notAllowed.statusCode()).isEqualTo(405);
    assertThat(notAllowed.getHeader("X-Taskora-Backend")).isEqualTo("notification");
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("notServedInT1")
  @DisplayName(
      "SC-NOTIF-020 aucune route push ni interne en T1 : même avec un jeton valide, 404 (T2 et T3"
          + " restent sur Symfony)")
  void pushAndInternalAreNotServed(String method, String path) {
    Response r = as(NotifData.BOB).request(method, path);
    assertThat(r.statusCode()).as("%s %s : %s", method, path, r.asString()).isEqualTo(404);
  }

  static Stream<Arguments> notServedInT1() {
    return Stream.of(
        Arguments.of("GET", "/api/push"),
        Arguments.of("POST", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/subscriptions"),
        Arguments.of("DELETE", "/api/push/devices/1"),
        Arguments.of("POST", "/api/push/test"),
        Arguments.of("POST", "/internal/notifications"),
        Arguments.of("GET", "/api/notificationsX"));
  }
}
