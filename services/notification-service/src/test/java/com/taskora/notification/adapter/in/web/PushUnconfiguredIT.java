package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ContractSchema;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.PushUnconfiguredTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** Les routes de T2 sans clés VAPID : SC-PUSH-001, SC-PUSH-007 (N-DV-9), SC-NOTIF-017. */
@ExtendWith(OutputCaptureExtension.class)
class PushUnconfiguredIT extends PushUnconfiguredTestBase {
  private static final String PATH_MARK = "sans-vapid-chemin";
  private static final String ENDPOINT = fcm(PATH_MARK);

  @Test
  @DisplayName("SC-PUSH-001 VAPID absent : configured false, publicKey \"\"")
  void notConfigured() {
    JsonNode body = jsonOk(config(BOB));
    assertThat(body.get("configured").asBoolean()).isFalse();
    assertThat(body.get("publicKey").isString()).isTrue();
    assertThat(body.get("publicKey").asString()).isEmpty();
    assertThat(ContractSchema.violations("PushConfig", body)).isEmpty();
  }

  @Test
  @DisplayName("SC-PUSH-001 VAPID absent : les appareils du compte restent listés")
  void devicesStillListed() {
    device(791, BOB, ENDPOINT, "2026-12-01 10:00:00");
    JsonNode body = jsonOk(config(BOB));
    assertThat(body.get("devices").valueStream().map(d -> d.get("id").asInt()).toList())
        .containsExactly(791);
  }

  @Test
  @DisplayName("SC-PUSH-001 VAPID absent : abonnement et désabonnement restent servis")
  void subscriptionsStillServed() {
    idOf(subscribe(BOB, subscription(ENDPOINT)));
    assertThat(unsubscribe(BOB, endpointBody(ENDPOINT)).statusCode()).isEqualTo(204);
    assertThat(rows()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 (N-DV-9) VAPID absent, abonnement du compte : 400 refus, aucune résolution, aucune"
          + " requête, ligne intacte")
  void testWithoutVapid() {
    device(792, BOB, ENDPOINT, "2026-12-01 10:00:00");
    var before = rows();
    stub(201);
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(pushRequests()).isEmpty();
    assertThat(PushServiceSimulator.RESOLVED).isEmpty();
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-007 (N-DV-9) ordre : endpoint inconnu → 404 avant le 400 « VAPID absent »")
  void notFoundBeforeNotConfigured() {
    assertError(test(BOB, fcm("inconnu")), 404, NOT_SUBSCRIBED);
  }

  @Test
  @DisplayName(
      "SC-PUSH-007 (N-DV-9) ordre : endpoint d'un autre → 404 avant le 400 « VAPID absent »")
  void someoneElsesBeforeNotConfigured() {
    device(793, ALICE, ENDPOINT, "2026-12-01 10:00:00");
    assertError(test(BOB, ENDPOINT), 404, NOT_SUBSCRIBED);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-017 VAPID absent : ni endpoint, ni clés, ni jeton, ni bannière dans les journaux")
  void nothingSensitiveLogged(CapturedOutput output) {
    device(794, BOB, ENDPOINT, "2026-12-01 10:00:00");
    int start = output.getAll().length();
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(output.getAll().substring(start))
        .doesNotContain(PATH_MARK)
        .doesNotContain(BROWSER.p256dh())
        .doesNotContain(BROWSER.auth())
        .doesNotContain(NotifData.token(BOB))
        .doesNotContain("vapid t=")
        .doesNotContain("activées sur cet appareil");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-017 VAPID absent : un seul WARN « push en échec kind=NOT_CONFIGURED » par id")
  void oneWarningWithoutVapid(CapturedOutput output) {
    device(795, BOB, ENDPOINT, "2026-12-01 10:00:00");
    int start = output.getAll().length();
    assertError(test(BOB, ENDPOINT), 400, REFUSED_MESSAGE);
    assertThat(output.getAll().substring(start).lines())
        .filteredOn(l -> l.contains("WARN") && l.contains("subscription=795"))
        .singleElement()
        .asString()
        .endsWith("push en échec kind=NOT_CONFIGURED subscription=795");
  }
}
