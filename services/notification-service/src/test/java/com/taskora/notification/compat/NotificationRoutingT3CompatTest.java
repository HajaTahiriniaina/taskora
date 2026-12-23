package com.taskora.notification.compat;

import static com.taskora.notification.compat.NotifCompatStack.CLAIM;
import static com.taskora.notification.compat.NotifCompatStack.MARKER;
import static com.taskora.notification.compat.NotifCompatStack.WEB;
import static com.taskora.notification.compat.NotifCompatStack.as;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.NotifCompatStack.Account;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-NOTIF-020 et SC-NOTIF-036 (critiques) — adresse fixe {@code web:8088} des notifications,
 * passes B3 ({@code -Dcompat.notification.t3=notification}) et C3 ({@code =api}, défaut).
 */
@Tag("compat")
class NotificationRoutingT3CompatTest {
  private static final String PATH = T3MirrorSeed.PATH;
  private static final String NOT_FOUND = "{\"error\":\"Ressource introuvable.\"}";

  private static Account alice;
  private static Account bob;

  @BeforeAll
  static void accounts() {
    alice = NotifCompatStack.register("Routage T3 A");
    bob = NotifCompatStack.register("Routage T3 B");
  }

  private static String upstreamMarker() {
    String upstream = System.getProperty("compat.notification.t3", "api");
    assertThat(upstream).isIn("api", "notification");
    return "notification".equals(upstream) ? "notification" : null;
  }

  private static byte[] bytes(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  static Stream<Arguments> relayed() {
    return Stream.of(
        Arguments.of("POST exact", "good", "{}", 400),
        Arguments.of("corps de 9 Kio", "good", " ".repeat(9 * 1024) + "{}", 400),
        Arguments.of("sans secret", "none", "{}", 401),
        Arguments.of("secret faux", "wrong", "{}", 401));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("relayed")
  @DisplayName("SC-NOTIF-036 POST exact relayé à l'amont T3, réponse et marqueur de cet amont")
  void relayedToTheT3Upstream(String label, String auth, String body, int status) {
    Response r = T3MirrorSeed.post(CLAIM, auth, bytes(body), alice);
    assertThat(r.statusCode()).as("%s : %s", label, r.asString()).isEqualTo(status);
    assertThat(NotifCompatStack.json(r).path("error").asString())
        .isEqualTo(
            status == 401 ? "Accès interne refusé." : "Le champ \"eventId\" est obligatoire.");
    assertThat(r.getHeader(MARKER)).as(label).isEqualTo(upstreamMarker());
  }

  @Test
  @DisplayName(
      "SC-NOTIF-036 avec une chaîne de requête, le POST est relayé à la même adresse de l'amont")
  void queryStringIsDropped() {
    Response r =
        as(CLAIM, null)
            .header(T3MirrorSeed.SECRET_HEADER, T3MirrorSeed.secret())
            .contentType("application/json")
            .body(bytes("{}"))
            .post(PATH + "?x=1");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(400);
    assertThat(r.getHeader(MARKER)).isEqualTo(upstreamMarker());
  }

  @Test
  @DisplayName("SC-NOTIF-036 une notification créée par web:8088 est visible de son destinataire")
  void createsThroughTheFixedAddress() {
    String body =
        "{\"eventId\":\""
            + UUID.randomUUID()
            + "\",\"type\":\"board_invite\",\"actorId\":"
            + alice.id()
            + ",\"recipientIds\":["
            + bob.id()
            + "],\"message\":\"t3-compat-routage\"}";
    Response r = T3MirrorSeed.post(CLAIM, "good", bytes(body), alice);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    assertThat(r.asString()).isEqualTo("{\"created\":1}");
    assertThat(r.getHeader(MARKER)).isEqualTo(upstreamMarker());
    Response list = as(WEB, bob).header("Host", NotifCompatStack.HOST).get("/api/notifications");
    assertThat(list.asString()).contains("t3-compat-routage");
    assertThat(list.getHeader(MARKER))
        .as("T3 ne déplace aucune route publique")
        .isNotEqualTo("notification");
  }

  @Test
  @DisplayName("SC-NOTIF-036 corps de 17 Kio : 413 de nginx, jamais relayé")
  void tooLarge() {
    Response r = T3MirrorSeed.post(CLAIM, "good", bytes(" ".repeat(17 * 1024) + "{}"), alice);
    assertThat(r.statusCode()).isEqualTo(413);
    assertThat(r.getHeader(MARKER)).isNull();
  }

  static Stream<Arguments> refused() {
    return Stream.of(
        Arguments.of("GET", PATH),
        Arguments.of("PUT", PATH),
        Arguments.of("PATCH", PATH),
        Arguments.of("DELETE", PATH),
        Arguments.of("OPTIONS", PATH),
        Arguments.of("POST", PATH + "/"),
        Arguments.of("POST", PATH + "/1"),
        Arguments.of("POST", PATH + "X"),
        Arguments.of("POST", "/internal/notification"),
        Arguments.of("POST", "/internal/Notifications"),
        Arguments.of("POST", "/api/notifications"));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("refused")
  @DisplayName("SC-NOTIF-036 autre méthode ou chemin voisin sur 8088 : 404 JSON de nginx")
  void refusedByNginx(String method, String path) {
    Response r =
        as(CLAIM, null)
            .header(T3MirrorSeed.SECRET_HEADER, T3MirrorSeed.secret())
            .request(method, path);
    assertThat(r.statusCode()).isEqualTo(404);
    assertThat(r.asString()).isEqualTo(NOT_FOUND);
    assertThat(r.getHeader(MARKER)).isNull();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("publicMethods")
  @DisplayName("SC-NOTIF-036 même chemin sur l'écoute 80 : 404, secret compris")
  void notOnThePublicListener(String method) {
    Response r =
        as(WEB, null)
            .header(T3MirrorSeed.SECRET_HEADER, T3MirrorSeed.secret())
            .request(method, PATH);
    assertThat(r.statusCode()).isEqualTo(404);
    assertThat(r.asString()).isEqualTo(NOT_FOUND);
    assertThat(r.getHeader(MARKER)).isNull();
  }

  static Stream<String> publicMethods() {
    return Stream.of("GET", "POST");
  }

  @Test
  @DisplayName("SC-NOTIF-036 le claim des invitations ne suit pas l'amont T3")
  void claimUnchanged() {
    Response r =
        as(CLAIM, null)
            .contentType("application/json")
            .body(bytes("{}"))
            .post("/internal/invitations/claim");
    assertThat(r.statusCode()).isEqualTo(401);
    assertThat(r.getHeader(MARKER)).isNotEqualTo("notification");
  }
}
