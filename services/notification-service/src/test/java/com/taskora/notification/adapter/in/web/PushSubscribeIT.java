package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.PushT2TestConfig;
import io.restassured.response.Response;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code POST /api/push/subscriptions} : SC-PUSH-001 à 004, EN5, EN6, N-DV-6, U13, N-DV-1 à 3.
 * Aucune inscription, acceptée ou refusée, ne fait appeler ni même résoudre un service push.
 */
class PushSubscribeIT extends PushConfiguredTestBase {

  @AfterEach
  void noOutboundCallDuringTheWholeClass() {
    assertThat(pushRequests()).as("requêtes reçues par le simulateur").isEmpty();
    assertThat(PushServiceSimulator.RESOLVED).as("hôtes résolus").isEmpty();
  }

  private void assertRefused(String body, String message) {
    assertError(subscribe(BOB, body), 400, message);
    assertThat(rows()).as("aucune ligne écrite").isEmpty();
  }

  @Test
  @DisplayName("SC-PUSH-001 abonnement : 201 {id}, une ligne du compte courant, kind web")
  void created() {
    String endpoint = fcm("neuf");
    int id = idOf(subscribe(BOB, subscription(endpoint)));
    assertThat(rows()).hasSize(1);
    Map<String, Object> row = rows().getFirst();
    assertThat(row.get("id")).isEqualTo(id);
    assertThat(row.get("user_id")).isEqualTo(BOB);
    assertThat(row.get("kind")).isEqualTo("web");
    assertThat(row.get("endpoint")).isEqualTo(endpoint);
    assertThat(row.get("endpoint_hash")).isEqualTo(sha256(endpoint));
    assertThat(row.get("p256dh")).isEqualTo(BROWSER.p256dh());
    assertThat(row.get("auth")).isEqualTo(BROWSER.auth());
    assertThat(row.get("device")).isEqualTo("Firefox de test");
    assertThat(row.get("last_success_at")).isNull();
  }

  @Test
  @DisplayName("SC-PUSH-001 created_at en heure murale de Paris, lue sur l'horloge injectée")
  void createdAtFromInjectedClock() {
    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    PushT2TestConfig.freezeAt(now);
    idOf(subscribe(BOB, subscription(fcm("horloge"))));
    assertThat(rows().getFirst().get("created_at"))
        .isEqualTo(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(now.atZone(ZoneId.of("Europe/Paris"))));
  }

  @Test
  @DisplayName("SC-PUSH-001 l'appareil abonné apparaît dans GET /api/push")
  void appearsInList() {
    String endpoint = fcm("visible");
    int id = idOf(subscribe(BOB, subscription(endpoint)));
    var devices = jsonOk(config(BOB)).get("devices");
    assertThat(devices.size()).isEqualTo(1);
    assertThat(devices.get(0).get("id").asInt()).isEqualTo(id);
    assertThat(devices.get(0).get("kind").asString()).isEqualTo("web");
    assertThat(devices.get(0).get("device").asString()).isEqualTo("Firefox de test");
    assertThat(devices.get(0).get("endpointHash").asString()).isEqualTo(sha256(endpoint));
    assertThat(devices.get(0).get("lastSuccessAt").isNull()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-PUSH-001 201 avec Content-Type application/json et Cache-Control no-cache, private")
  void createdHeaders() {
    Response r = subscribe(BOB, subscription(fcm("entetes")));
    idOf(r);
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://fcm.googleapis.com/fcm/send/abc:APA91b",
        "https://updates.push.services.mozilla.com/wpush/v2/gAAAA",
        "https://push.services.mozilla.com/x",
        "https://web.push.apple.com/QGx",
        "https://wns2-par02p.notify.windows.com/w/?token=BQYAAAD%2bx"
      })
  @DisplayName("SC-PUSH-002 endpoints des services de navigateur : acceptés, stockés tels quels")
  void allowed(String endpoint) {
    idOf(subscribe(BOB, subscription(endpoint)));
    assertThat(rows()).extracting(r -> r.get("endpoint")).containsExactly(endpoint);
  }

  static Stream<String> refusedEndpoints() {
    String base = "https://fcm.googleapis.com/fcm/send/";
    return Stream.of(
        "http://fcm.googleapis.com/fcm/send/x",
        "https://fcm.googleapis.com:8443/fcm/send/x",
        "https://user@fcm.googleapis.com/fcm/send/x",
        "https://user:pw@fcm.googleapis.com/fcm/send/x",
        "https://169.254.169.254/latest/meta-data",
        "https://127.0.0.1/x",
        "https://[::1]/x",
        "https://evil.com/fcm.googleapis.com",
        "https://evil.com/fcm/send/x",
        "https://fcm.googleapis.com.evil.com/x",
        base + "a".repeat(2_001 - base.length()),
        base + "a".repeat(5_000),
        "");
  }

  @ParameterizedTest(name = "[{index}]")
  @MethodSource("refusedEndpoints")
  @DisplayName("SC-PUSH-002 corpus anti-SSRF : 400, aucune ligne, aucun appel")
  void refusedEndpoint(String endpoint) {
    assertRefused(subscription(endpoint), ENDPOINT_MESSAGE);
  }

  @ParameterizedTest(name = "[{index}]")
  @ValueSource(
      strings = {
        "https://fcm.googleapis.com:0/fcm/send/x",
        "https://fcm.googleapis.com:/fcm/send/x",
        "https://fcm.googleapis.com:443/fcm/send/x",
        "https://@fcm.googleapis.com/fcm/send/x"
      })
  @DisplayName(
      "SC-PUSH-002 (N-DV-1) port :0, vide ou explicite, informations d'utilisateur vides : 400")
  void refusedPortOrUserInfo(String endpoint) {
    assertRefused(subscription(endpoint), ENDPOINT_MESSAGE);
  }

  @ParameterizedTest(name = "[{index}]")
  @ValueSource(
      strings = {
        "https://fcm.googleapis.com/fcm/send/a\u0001b",
        "https://fcm.googleapis.com/fcm/send/a\tb",
        "https://fcm.googleapis.com/fcm/send/a b",
        "https://fcm.googleapis.com/fcm/send/a\u007fb",
        "https://fcm.googleapis.com/fcm/send/é"
      })
  @DisplayName("SC-PUSH-002 (N-DV-2) caractère de contrôle, espace, DEL ou non-ASCII : 400")
  void refusedNonAsciiUri(String endpoint) {
    assertRefused(subscription(endpoint), ENDPOINT_MESSAGE);
  }

  @ParameterizedTest(name = "[{index}]")
  @ValueSource(strings = {"https://-a.push.apple.com/x", "https://a..push.apple.com/x"})
  @DisplayName(
      "SC-PUSH-002 (N-DV-3) hôte lu différemment par parse_url et par l'analyseur d'envoi : 400")
  void refusedHostMismatch(String endpoint) {
    assertRefused(subscription(endpoint), ENDPOINT_MESSAGE);
  }

  static Stream<Arguments> invalidKeys() {
    String p = BROWSER.p256dh();
    String a = BROWSER.auth();
    return Stream.of(
        Arguments.of("p256dh de 10 caractères", "A".repeat(10), a),
        Arguments.of("p256dh de 19 caractères", "A".repeat(19), a),
        Arguments.of("p256dh de 201 caractères", "A".repeat(201), a),
        Arguments.of("p256dh avec +", "+" + p.substring(1), a),
        Arguments.of("p256dh avec /", "/" + p.substring(1), a),
        Arguments.of("p256dh absente", null, a),
        Arguments.of("auth de 7 caractères", p, "A".repeat(7)),
        Arguments.of("auth de 101 caractères", p, "A".repeat(101)),
        Arguments.of("auth avec +", p, "+" + a.substring(1)),
        Arguments.of("auth avec /", p, "/" + a.substring(1)),
        Arguments.of("auth absent", p, null));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("invalidKeys")
  @DisplayName("SC-PUSH-003 clés invalides : 400 « Clés de notification invalides. », aucune ligne")
  void refusedKeys(String label, String p256dh, String auth) {
    assertRefused(subscription(fcm("cles"), p256dh, auth, "x"), KEYS_MESSAGE);
  }

  @Test
  @DisplayName("SC-PUSH-003 endpoint ET clés invalides : le message de l'endpoint d'abord")
  void endpointBeforeKeys() {
    assertRefused(subscription("https://evil.com/x", "A", "B", "x"), ENDPOINT_MESSAGE);
  }

  @Test
  @DisplayName("SC-PUSH-003 bornes basses acceptées : p256dh de 20 caractères, auth de 8")
  void keyLowerBounds() {
    int id = idOf(subscribe(BOB, subscription(fcm("bornes"), "A".repeat(20), "B".repeat(8), "x")));
    assertThat(id).isPositive();
  }

  @Test
  @DisplayName("SC-PUSH-003 bornes hautes acceptées : p256dh de 200 caractères, auth de 100")
  void keyUpperBounds() {
    int id =
        idOf(subscribe(BOB, subscription(fcm("bornes"), "A".repeat(200), "B".repeat(100), "x")));
    assertThat(id).isPositive();
  }

  @ParameterizedTest(name = "endpoint = {0}")
  @ValueSource(
      strings = {"12", "1.5", "[]", "[\"https://fcm.googleapis.com/x\"]", "{}", "true", "null"})
  @DisplayName("SC-NOTIF-024 (EN5) endpoint non chaîne : 400 avec le message de l'endpoint")
  void nonStringEndpoint(String raw) {
    assertRefused(
        "{\"endpoint\":"
            + raw
            + ",\"keys\":{\"p256dh\":\""
            + BROWSER.p256dh()
            + "\",\"auth\":\""
            + BROWSER.auth()
            + "\"}}",
        ENDPOINT_MESSAGE);
  }

  static Stream<String> nonStringKeys() {
    String p = "\"" + BROWSER.p256dh() + "\"";
    String a = "\"" + BROWSER.auth() + "\"";
    return Stream.of(
        "\"des clés\"",
        "[]",
        "[" + p + "," + a + "]",
        "null",
        "12",
        "{\"p256dh\":-1234567890123456789,\"auth\":" + a + "}",
        "{\"p256dh\":[" + p + "],\"auth\":" + a + "}",
        "{\"p256dh\":" + p + ",\"auth\":12345678}",
        "{\"p256dh\":" + p + ",\"auth\":true}");
  }

  @ParameterizedTest(name = "[{index}]")
  @MethodSource("nonStringKeys")
  @DisplayName("SC-NOTIF-024 (EN5) keys ou une clé non chaîne : 400 avec le message des clés")
  void nonStringKeys(String keys) {
    assertRefused("{\"endpoint\":\"" + fcm("types") + "\",\"keys\":" + keys + "}", KEYS_MESSAGE);
  }

  @Test
  @DisplayName("SC-NOTIF-024 (EN6) saut de ligne final dans p256dh : 400 clés")
  void trailingNewlineInP256dh() {
    assertRefused(
        subscription(fcm("lf"), BROWSER.p256dh() + "\n", BROWSER.auth(), "x"), KEYS_MESSAGE);
  }

  @Test
  @DisplayName("SC-NOTIF-024 (EN6) saut de ligne final dans auth : 400 clés")
  void trailingNewlineInAuth() {
    assertRefused(
        subscription(fcm("lf"), BROWSER.p256dh(), BROWSER.auth() + "\n", "x"), KEYS_MESSAGE);
  }

  @Test
  @DisplayName("SC-NOTIF-024 (EN6) saut de ligne final dans le chemin de l'endpoint : 400 endpoint")
  void trailingNewlineInEndpoint() {
    assertRefused(subscription(fcm("lf") + "\n"), ENDPOINT_MESSAGE);
  }

  @ParameterizedTest(name = "device = {0}")
  @ValueSource(
      strings = {"[]", "true", "12", "{\"a\":1}", "null", "\"0\"", "\"  \"", "\"\"", "\" 0 \""})
  @DisplayName("SC-NOTIF-024 (N-DV-6) device non chaîne, vide après trim ou « 0 » : stocké NULL")
  void deviceStoredAsNull(String raw) {
    idOf(
        subscribe(
            BOB,
            "{\"endpoint\":\""
                + fcm("device")
                + "\",\"keys\":{\"p256dh\":\""
                + BROWSER.p256dh()
                + "\",\"auth\":\""
                + BROWSER.auth()
                + "\"},\"device\":"
                + raw
                + "}"));
    assertThat(rows()).hasSize(1);
    assertThat(rows().getFirst().get("device")).isNull();
  }

  static Stream<Arguments> devices() {
    return Stream.of(
        Arguments.of("rogné comme trim de PHP", " \t\n\r\u0000\u000bChrome \n", "Chrome"),
        Arguments.of("espace insécable conservé", " Chrome ", " Chrome "),
        Arguments.of("120 points de code conservés", "a".repeat(120), "a".repeat(120)),
        Arguments.of("121 caractères coupés à 120", "a".repeat(121), "a".repeat(120)),
        Arguments.of(
            "121 points de code dont des emoji coupés à 120",
            "🎉".repeat(10) + "é".repeat(109) + "🎉🎉",
            "🎉".repeat(10) + "é".repeat(109) + "🎉"));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("devices")
  @DisplayName("SC-NOTIF-024 (N-DV-6) device chaîne : trim PHP puis 120 points de code")
  void deviceStoredTrimmedAndCut(String label, String sent, String stored) {
    idOf(subscribe(BOB, subscription(fcm("device"), BROWSER.p256dh(), BROWSER.auth(), sent)));
    assertThat(rows().getFirst().get("device")).isEqualTo(stored);
  }

  @Test
  @DisplayName("SC-NOTIF-024 (U13) corps vide = {} : 400 avec le message de l'endpoint")
  void emptyBody() {
    assertRefused(null, ENDPOINT_MESSAGE);
  }

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(strings = {"[]", "[1,2]", "\"x\"", "null", "12", "true", "{pas du json", "{"})
  @DisplayName("SC-NOTIF-024 (U13) corps non objet ou JSON invalide : 400 « JSON invalide. »")
  void nonObjectBody(String body) {
    assertRefused(body, JSON_MESSAGE);
  }

  @Test
  @DisplayName(
      "SC-PUSH-004 endpoint d'Alice réabonné par Bob : une ligne, propriétaire Bob, même id, clés et"
          + " libellé à jour, created_at, last_success_at, kind et endpoint conservés")
  void reattached() {
    String endpoint = fcm("partage");
    device(741, ALICE, endpoint, "A".repeat(87), "B".repeat(22), "Ancien", "2026-07-01 09:08:07");
    NotifData.exec(
        "UPDATE taskora.push_subscription SET last_success_at = '2026-07-02 10:11:12' WHERE id = 741");
    int id = idOf(subscribe(BOB, subscription(endpoint, BROWSER.p256dh(), BROWSER.auth(), "Neuf")));
    assertThat(id).isEqualTo(741);
    List<Map<String, Object>> rows = rows();
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.getFirst();
    assertThat(row.get("user_id")).isEqualTo(BOB);
    assertThat(row.get("kind")).isEqualTo("web");
    assertThat(row.get("endpoint")).isEqualTo(endpoint);
    assertThat(row.get("created_at")).isEqualTo("2026-07-01 09:08:07");
    assertThat(row.get("last_success_at")).isEqualTo("2026-07-02 10:11:12");
    assertThat(row.get("p256dh")).isEqualTo(BROWSER.p256dh());
    assertThat(row.get("auth")).isEqualTo(BROWSER.auth());
    assertThat(row.get("device")).isEqualTo("Neuf");
  }

  @Test
  @DisplayName("SC-PUSH-004 après le rattachement, Alice ne voit plus l'appareil, Bob le voit")
  void reattachedVisibility() {
    String endpoint = fcm("partage");
    device(742, ALICE, endpoint, "2026-07-01 09:08:07");
    idOf(subscribe(BOB, subscription(endpoint)));
    assertThat(jsonOk(config(ALICE)).get("devices").size()).isZero();
    assertThat(jsonOk(config(BOB)).get("devices").get(0).get("id").asInt()).isEqualTo(742);
  }

  @Test
  @DisplayName(
      "SC-PUSH-004 réabonnement par le même compte : même id, device remis à NULL s'il est absent")
  void resubscribedBySameAccount() {
    String endpoint = fcm("meme");
    device(743, BOB, endpoint, "2026-07-01 09:08:07");
    int id = idOf(subscribe(BOB, subscription(endpoint, BROWSER.p256dh(), BROWSER.auth(), null)));
    assertThat(id).isEqualTo(743);
    assertThat(rows()).hasSize(1);
    assertThat(rows().getFirst().get("device")).isNull();
  }
}
