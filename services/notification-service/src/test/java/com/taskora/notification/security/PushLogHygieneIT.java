package com.taskora.notification.security;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.VapidJwt;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * SC-NOTIF-017 (volet T2) — parcours des 5 routes (succès, refus, expiration, délai, endpoint
 * stocké hors liste) : aucune valeur sensible dans les journaux, un {@code WARN} par échec de la
 * forme de N-ADR-3 point 6. Le cas NOT_CONFIGURED est couvert par {@code PushUnconfiguredIT}.
 */
@ExtendWith(OutputCaptureExtension.class)
class PushLogHygieneIT extends PushConfiguredTestBase {
  private static final String MARK = "sentinelle-t2-chemin-" + Sentinels.hex(8);

  private String endpoint(int id) {
    return fcm(MARK + "-" + id);
  }

  private void subscribed(int id) {
    device(id, BOB, endpoint(id), "2026-12-01 10:00:00");
  }

  private void answer(int id, int status, int delayMillis) {
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathEqualTo("/fcm/send/" + MARK + "-" + id))
            .willReturn(aResponse().withStatus(status).withFixedDelay(delayMillis)));
  }

  private static List<String> warningsOf(String logs, int subscription) {
    return logs.lines()
        .filter(l -> l.contains("WARN"))
        .filter(l -> l.endsWith("subscription=" + subscription))
        .toList();
  }

  private static void assertSingleWarning(String logs, int subscription, String expected) {
    assertThat(warningsOf(logs, subscription))
        .as("WARN de l'abonnement %d", subscription)
        .singleElement()
        .asString()
        .endsWith(expected + " subscription=" + subscription);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-017 parcours complet des 5 routes : ni endpoint, ni chemin, ni p256dh, ni auth, ni"
          + " JWT, ni clé VAPID, ni bannière dans les journaux ; un WARN par échec")
  void fullJourney(CapturedOutput output) {
    int start = output.getAll().length();
    String token = NotifData.token(BOB);
    String fresh = endpoint(1);
    int id = idOf(subscribe(BOB, subscription(fresh)));
    jsonOk(config(BOB));
    answer(1, 201, 0);
    jsonOk(test(BOB, fresh));
    String authorization = pushRequests().getFirst().getHeader("Authorization");
    VapidJwt jwt = VapidJwt.parse(authorization);

    subscribed(9101);
    answer(9101, 500, 0);
    assertError(test(BOB, endpoint(9101)), 400, REFUSED_MESSAGE);

    subscribed(9102);
    answer(9102, 410, 0);
    assertError(test(BOB, endpoint(9102)), 400, REFUSED_MESSAGE);

    subscribed(9103);
    answer(9103, 201, 12_000);
    assertError(test(BOB, endpoint(9103)), 400, REFUSED_MESSAGE);

    String outside = "https://evil.exemple.test/" + MARK;
    device(9104, BOB, outside, "2026-12-01 10:00:00");
    assertError(test(BOB, outside), 400, REFUSED_MESSAGE);

    assertError(
        subscribe(BOB, subscription("https://evil.exemple.test/" + MARK)), 400, ENDPOINT_MESSAGE);
    assertError(
        subscribe(BOB, subscription(fresh, "+" + BROWSER.p256dh(), BROWSER.auth(), "x")),
        400,
        KEYS_MESSAGE);
    assertThat(unsubscribe(BOB, endpointBody(fresh)).statusCode()).isEqualTo(204);
    subscribed(9105);
    assertThat(remove(BOB, "9105").statusCode()).isEqualTo(204);
    assertError(remove(BOB, "9105"), 404, DEVICE_NOT_FOUND);

    String logs = output.getAll().substring(start);
    assertThat(logs)
        .doesNotContain(MARK)
        .doesNotContain(BROWSER.p256dh())
        .doesNotContain(BROWSER.auth())
        .doesNotContain(token)
        .doesNotContain("vapid t=")
        .doesNotContain(jwt.claimsSegment())
        .doesNotContain(Sentinels.VAPID.publicKey())
        .doesNotContain(Sentinels.VAPID.privateKey())
        .doesNotContain(Sentinels.SUBJECT)
        .doesNotContain("activées sur cet appareil");
    assertSingleWarning(logs, 9101, "push refusé status=500 host=" + PushServiceSimulator.FCM);
    assertSingleWarning(logs, 9103, "push en échec kind=TIMEOUT host=" + PushServiceSimulator.FCM);
    assertSingleWarning(logs, 9104, "push en échec kind=NOT_ALLOWED");
    assertThat(warningsOf(logs, 9102)).as("un WARN au plus pour l'expiration").hasSizeLessThan(2);
    assertThat(warningsOf(logs, id)).as("aucun WARN pour le succès").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-017 refus 401 et 403 d'un service push : « push refusé status=… » avec hôte et id")
  void vapidRefusalIsVisible(CapturedOutput output) {
    subscribed(9111);
    answer(9111, 401, 0);
    assertError(test(BOB, endpoint(9111)), 400, REFUSED_MESSAGE);
    subscribed(9112);
    answer(9112, 403, 0);
    assertError(test(BOB, endpoint(9112)), 400, REFUSED_MESSAGE);
    assertSingleWarning(
        output.getAll(), 9111, "push refusé status=401 host=" + PushServiceSimulator.FCM);
    assertSingleWarning(
        output.getAll(), 9112, "push refusé status=403 host=" + PushServiceSimulator.FCM);
  }
}
