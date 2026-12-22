package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.PushConfiguredTestBase;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SC-PUSH-008 (critique, IDOR) — {@code DELETE /api/push/subscriptions}. */
class PushUnsubscribeIT extends PushConfiguredTestBase {
  private List<Map<String, Object>> before;

  @BeforeEach
  void devices() {
    device(771, BOB, fcm("desabo-bob"), "2026-12-01 10:00:00");
    device(772, ALICE, fcm("desabo-alice"), "2026-12-01 10:00:00");
    before = rows();
  }

  private static void assertNoContent(Response r) {
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(204);
    assertThat(r.asString()).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-PUSH-008 désabonnement de mon navigateur : 204, ma ligne supprimée, les autres intactes")
  void mine() {
    assertNoContent(unsubscribe(BOB, endpointBody(fcm("desabo-bob"))));
    assertThat(exists(771)).isFalse();
    assertThat(exists(772)).isTrue();
  }

  @Test
  @DisplayName("SC-PUSH-008 endpoint d'un autre compte : 204, ligne intacte")
  void someoneElses() {
    assertNoContent(unsubscribe(BOB, endpointBody(fcm("desabo-alice"))));
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-008 endpoint inconnu : 204, rien supprimé")
  void unknown() {
    assertNoContent(unsubscribe(BOB, endpointBody(fcm("jamais-vu"))));
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(
      strings = {
        "{}",
        "{\"autre\":1}",
        "{\"endpoint\":null}",
        "{\"endpoint\":12}",
        "{\"endpoint\":true}",
        "{\"endpoint\":[\"https://fcm.googleapis.com/fcm/send/desabo-bob\"]}",
        "{\"endpoint\":{}}",
        "{\"endpoint\":\"\"}"
      })
  @DisplayName("SC-PUSH-008 endpoint absent, vide ou non chaîne : 204, rien supprimé")
  void absentOrNotAString(String body) {
    assertNoContent(unsubscribe(BOB, body));
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-008 corps vide : 204, rien supprimé")
  void emptyBody() {
    assertNoContent(unsubscribe(BOB, null));
    assertThat(rows()).isEqualTo(before);
  }

  @ParameterizedTest(name = "corps {0}")
  @ValueSource(strings = {"[]", "[1]", "\"x\"", "null", "{pas du json"})
  @DisplayName(
      "SC-PUSH-008 (U13) corps non objet ou JSON invalide : 400 « JSON invalide. », rien supprimé")
  void nonObjectBody(String body) {
    assertError(unsubscribe(BOB, body), 400, JSON_MESSAGE);
    assertThat(rows()).isEqualTo(before);
  }

  @Test
  @DisplayName("SC-PUSH-008 désabonnement rejoué : 204 les deux fois")
  void idempotent() {
    assertNoContent(unsubscribe(BOB, endpointBody(fcm("desabo-bob"))));
    assertNoContent(unsubscribe(BOB, endpointBody(fcm("desabo-bob"))));
  }
}
