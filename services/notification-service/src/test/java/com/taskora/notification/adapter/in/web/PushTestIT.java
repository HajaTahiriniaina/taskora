package com.taskora.notification.adapter.in.web;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.notification.support.ContractSchema;
import com.taskora.notification.support.EcKeys;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.PushT2TestConfig;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.VapidJwt;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * SC-PUSH-007 (important) — {@code POST /api/push/test} contre le service push simulé : requête
 * émise, rapport d'envoi, refus, expiration, délai, liste blanche à l'envoi, EN10, EN11, U13.
 */
@ExtendWith(OutputCaptureExtension.class)
class PushTestIT extends PushConfiguredTestBase {
  private static final int DEVICE = 781;
  private static final String ENDPOINT = fcm("banniere");

  @BeforeEach
  void subscribedBob() {
    device(DEVICE, BOB, ENDPOINT, "2026-12-01 10:00:00");
  }

  private static Object lastSuccessAt() {
    return rows().stream()
        .filter(r -> Integer.valueOf(DEVICE).equals(r.get("id")))
        .findFirst()
        .orElseThrow()
        .get("last_success_at");
  }

  private LoggedRequest sentOnce() {
    stub(201);
    jsonOk(test(BOB, ENDPOINT));
    assertThat(pushRequests()).hasSize(1);
    return pushRequests().getFirst();
  }

  @Test
  @DisplayName("SC-PUSH-007 navigateur abonné : 200 {\"sent\":true}")
  void sent() {
    stub(201);
    Response r = test(BOB, ENDPOINT);
    JsonNode body = jsonOk(r);
    assertThat(body.size()).isEqualTo(1);
    assertThat(body.get("sent").asBoolean()).isTrue();
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
  }

  @Test
  @DisplayName("SC-PUSH-007 une seule requête, POST sur l'endpoint stocké, en-têtes de web-push")
  void requestHeaders() {
    LoggedRequest request = sentOnce();
    assertThat(request.getMethod().getName()).isEqualTo("POST");
    assertThat(request.getUrl()).isEqualTo("/fcm/send/banniere");
    assertThat(request.getHeader("Content-Encoding")).isEqualTo("aes128gcm");
    assertThat(request.getHeader("Content-Type")).isEqualTo("application/octet-stream");
    assertThat(request.getHeader("TTL")).isEqualTo("86400");
    assertThat(request.getHeader("Urgency")).isEqualTo("normal");
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 Authorization « vapid t=<JWT>, k=<clé publique configurée> », JWT vérifié, aud ="
          + " schéma et hôte de l'endpoint")
  void vapid() {
    VapidJwt jwt = VapidJwt.parse(sentOnce().getHeader("Authorization"));
    assertThat(jwt.k()).isEqualTo(Sentinels.VAPID.publicKey());
    assertThat(jwt.verifies(Sentinels.VAPID.publicKey())).isTrue();
    assertThat(JSON.readTree(jwt.claims()).get("aud").asString())
        .isEqualTo("https://fcm.googleapis.com");
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 texte clair déchiffré : charge de test octet pour octet (\\/profile), complétée à"
          + " 2 820 octets")
  void payload() {
    var decrypted = BROWSER.decrypt(sentOnce().getBody());
    assertThat(new String(decrypted.payload(), StandardCharsets.UTF_8))
        .isEqualTo(
            "{\"title\":\"Taskora\",\"body\":\"Les notifications sont activées sur cet appareil"
                + " 🎉\",\"url\":\"\\/profile\",\"tag\":\"test\"}");
    assertThat(decrypted.record()).hasSize(2820);
  }

  @Test
  @DisplayName("SC-PUSH-007 succès : last_success_at posé en heure de Paris (horloge injectée)")
  void lastSuccess() {
    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    PushT2TestConfig.freezeAt(now);
    sentOnce();
    assertThat(lastSuccessAt())
        .isEqualTo(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(now.atZone(ZoneId.of("Europe/Paris"))));
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 succès : seul l'abonnement visé reçoit last_success_at (rapport par id)")
  void onlyTargetIsTouched() {
    device(782, BOB, fcm("autre-navigateur"), "2026-12-01 10:00:00");
    sentOnce();
    assertThat(lastSuccessAt()).isNotNull();
    assertThat(rows().stream().filter(r -> Integer.valueOf(782).equals(r.get("id"))).findFirst())
        .hasValueSatisfying(r -> assertThat(r.get("last_success_at")).isNull());
  }

  private void assertNotSubscribed(Response r) {
    assertError(r, 404, NOT_SUBSCRIBED);
    assertThat(pushRequests()).isEmpty();
    assertThat(PushServiceSimulator.RESOLVED).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 endpoint inconnu : 404 « Ce navigateur n’est pas abonné… », aucun appel")
  void unknownEndpoint() {
    assertNotSubscribed(test(BOB, fcm("jamais-abonne")));
  }

  @Test
  @DisplayName("SC-PUSH-007 endpoint d'un autre compte : même 404, aucun appel, ligne intacte")
  void someoneElsesEndpoint() {
    var before = rows();
    assertNotSubscribed(test(ALICE, ENDPOINT));
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(
      strings = {
        "{}",
        "{\"endpoint\":null}",
        "{\"endpoint\":12}",
        "{\"endpoint\":true}",
        "{\"endpoint\":[\"https://fcm.googleapis.com/fcm/send/banniere\"]}",
        "{\"endpoint\":\"\"}"
      })
  @DisplayName("SC-PUSH-007 endpoint absent, vide ou non chaîne : traité comme inconnu, 404")
  void absentOrNotAString(String body) {
    assertNotSubscribed(send(BOB, "POST", TEST, body));
  }

  @Test
  @DisplayName("SC-PUSH-007 corps vide : 404 comme un endpoint inconnu")
  void emptyBody() {
    assertNotSubscribed(send(BOB, "POST", TEST, null));
  }

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(strings = {"[]", "[1]", "\"x\"", "null", "{pas du json"})
  @DisplayName(
      "SC-PUSH-007 (U13) corps non objet ou JSON invalide : 400 « JSON invalide. », aucun appel")
  void nonObjectBody(String body) {
    assertError(send(BOB, "POST", TEST, body), 400, JSON_MESSAGE);
    assertThat(pushRequests()).isEmpty();
  }

  @ParameterizedTest(name = "service push {0}")
  @ValueSource(ints = {400, 401, 403, 413, 429, 500, 502, 503})
  @DisplayName(
      "SC-PUSH-007 refus du service push : 400, un seul appel, ligne conservée sans succès")
  void refused(int status) {
    var before = rows();
    stub(status);
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(pushRequests()).hasSize(1);
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "service push {0}")
  @ValueSource(ints = {301, 302, 307, 308})
  @DisplayName("SC-PUSH-007 redirection du service push : 400, jamais suivie, ligne conservée")
  void redirected(int status) {
    var before = rows();
    PushServiceSimulator.SERVER.stubFor(
        WireMock.post(anyUrl())
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader(
                        "Location", "https://" + PushServiceSimulator.APPLE + "/ailleurs")));
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(pushRequests()).hasSize(1);
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "service push {0}")
  @ValueSource(ints = {404, 410})
  @DisplayName("SC-PUSH-007 abonnement expiré (404, 410) : ligne supprimée puis 400")
  void expired(int status) {
    device(783, BOB, fcm("survivant"), "2026-12-01 10:00:00");
    stub(status);
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(exists(DEVICE)).isFalse();
    assertThat(exists(783)).isTrue();
  }

  @Test
  @DisplayName("SC-PUSH-007 service push muet plus de 8 s : 400 en moins de 9 s, ligne conservée")
  void slowService() {
    var before = rows();
    assertPushIsServed();
    PushServiceSimulator.SERVER.stubFor(
        WireMock.post(anyUrl()).willReturn(aResponse().withStatus(201).withFixedDelay(12_000)));
    long start = System.nanoTime();
    Response r = test(BOB, ENDPOINT);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
    assertError(r, 400, REFUSED_MESSAGE);
    assertThat(elapsed).isBetween(Duration.ofMillis(7_000), Duration.ofSeconds(9));
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "https://evil.exemple.test/fcm/send/x",
        "http://fcm.googleapis.com/fcm/send/x",
        "https://fcm.googleapis.com:8443/fcm/send/x",
        "https://169.254.169.254/latest/meta-data"
      })
  @DisplayName(
      "SC-PUSH-007 endpoint stocké hors liste blanche : 400, aucune résolution, aucun appel")
  void storedOutsideAllowlist(String endpoint) {
    device(784, BOB, endpoint, "2026-12-01 10:00:00");
    assertError(test(BOB, endpoint), 400, REFUSED_MESSAGE);
    assertThat(pushRequests()).isEmpty();
    assertThat(PushServiceSimulator.RESOLVED).isEmpty();
    assertThat(exists(784)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 (EN10) p256dh stocké hors courbe : 400, aucun appel, journal par id seulement")
  void keyOffCurve(CapturedOutput output) {
    byte[] point = new byte[65];
    Arrays.fill(point, (byte) 1);
    point[0] = 4;
    String p256dh = EcKeys.b64(point);
    String endpoint = fcm("hors-courbe-chemin");
    device(785, BOB, endpoint, p256dh, BROWSER.auth(), "Cassé", "2026-12-01 10:00:00");
    assertError(test(BOB, endpoint), 400, REFUSED_MESSAGE);
    assertThat(pushRequests()).isEmpty();
    assertThat(exists(785)).isTrue();
    assertThat(output.getAll().lines().filter(l -> l.contains("subscription=785")).toList())
        .singleElement()
        .asString()
        .contains("WARN")
        .contains("push en échec kind=INVALID_SUBSCRIPTION");
    assertThat(output.getAll())
        .doesNotContain(p256dh)
        .doesNotContain(BROWSER.auth())
        .doesNotContain("hors-courbe-chemin");
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 (EN11) hôte en majuscules : succès et last_success_at mis à jour (rapport par id)")
  void upperCaseHostDelivered() {
    String endpoint = "https://FCM.GOOGLEAPIS.COM/fcm/send/majuscules";
    device(786, BOB, endpoint, "2026-12-01 10:00:00");
    stub(201);
    jsonOk(test(BOB, endpoint));
    assertThat(pushRequests()).hasSize(1);
    assertThat(rows().stream().filter(r -> Integer.valueOf(786).equals(r.get("id"))).findFirst())
        .hasValueSatisfying(r -> assertThat(r.get("last_success_at")).isNotNull());
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 (EN11) hôte en majuscules, 410 : la ligne est supprimée (rapport par id)")
  void upperCaseHostExpired() {
    String endpoint = "https://FCM.GOOGLEAPIS.COM/fcm/send/majuscules-expire";
    device(787, BOB, endpoint, "2026-12-01 10:00:00");
    stub(410);
    assertError(test(BOB, endpoint), 400, REFUSED_MESSAGE);
    assertThat(exists(787)).isFalse();
  }

  @Test
  @DisplayName("SC-PUSH-007 le 200 est conforme au contrat : un seul membre sent = true")
  void contractShape() {
    stub(201);
    JsonNode body = jsonOk(test(BOB, ENDPOINT));
    assertThat(body).isEqualTo(JSON.readTree("{\"sent\":true}"));
    assertThat(ContractSchema.violations("Error", body)).as("pas une erreur").isNotEmpty();
  }
}
