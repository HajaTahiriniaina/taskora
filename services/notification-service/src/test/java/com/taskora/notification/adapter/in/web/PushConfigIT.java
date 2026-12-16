package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ContractSchema;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.Sentinels;
import io.restassured.response.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

/** SC-PUSH-001 (critique) — {@code GET /api/push} avec VAPID configuré (N-ADR-12, contrat). */
class PushConfigIT extends PushConfiguredTestBase {

  private JsonNode devices(int userId) {
    return jsonOk(config(userId)).get("devices");
  }

  @Test
  @DisplayName("SC-PUSH-001 sans appareil : configured true, clé publique configurée, liste vide")
  void configuredWithoutDevice() {
    JsonNode body = jsonOk(config(BOB));
    assertThat(body.get("configured").asBoolean()).isTrue();
    assertThat(body.get("publicKey").asString()).isEqualTo(Sentinels.VAPID.publicKey());
    assertThat(body.get("devices").isArray()).isTrue();
    assertThat(body.get("devices").size()).isZero();
  }

  @Test
  @DisplayName("SC-PUSH-001 en-têtes de JsonResponse : application/json, no-cache, private")
  void headers() {
    Response r = config(BOB);
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(200);
    assertThat(r.getHeader("Content-Type")).isEqualTo("application/json");
    assertThat(r.getHeader("Cache-Control")).isEqualTo("no-cache, private");
  }

  @Test
  @DisplayName("SC-PUSH-001 un appareil : tous les champs du contrat, lastSuccessAt null")
  void oneDevice() {
    String endpoint = fcm("un");
    device(701, BOB, endpoint, "2026-12-01 17:00:00");
    JsonNode list = devices(BOB);
    assertThat(list.size()).isEqualTo(1);
    JsonNode d = list.get(0);
    assertThat(d.get("id").asInt()).isEqualTo(701);
    assertThat(d.get("kind").asString()).isEqualTo("web");
    assertThat(d.get("device").asString()).isEqualTo("Appareil 701");
    assertThat(d.get("endpointHash").asString()).isEqualTo(sha256(endpoint));
    assertThat(d.get("createdAt").asString()).isEqualTo("2026-12-01T17:00:00+01:00");
    assertThat(d.has("lastSuccessAt")).isTrue();
    assertThat(d.get("lastSuccessAt").isNull()).isTrue();
  }

  @Test
  @DisplayName("SC-PUSH-001 device NULL en base : rendu null, membre présent")
  void nullLabel() {
    device(
        702,
        BOB,
        fcm("sans-libelle"),
        BROWSER.p256dh(),
        BROWSER.auth(),
        null,
        "2026-12-01 17:00:00");
    JsonNode d = devices(BOB).get(0);
    assertThat(d.has("device")).isTrue();
    assertThat(d.get("device").isNull()).isTrue();
  }

  @Test
  @DisplayName(
      "SC-PUSH-001 endpointHash recalculé depuis l'endpoint, même si la colonne est fausse")
  void hashIsRecomputed() {
    String endpoint = fcm("hachage");
    device(703, BOB, endpoint, "2026-12-01 17:00:00");
    NotifData.exec(
        "UPDATE taskora.push_subscription SET endpoint_hash = REPEAT('f', 64) WHERE id = 703");
    assertThat(devices(BOB).get(0).get("endpointHash").asString()).isEqualTo(sha256(endpoint));
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    "2026-12-01 17:00:00, 2026-12-01T17:00:00+01:00",
    "2026-07-01 12:00:00, 2026-07-01T12:00:00+02:00",
    "2026-10-25 01:59:59, 2026-10-25T01:59:59+02:00",
    "2026-10-25 02:30:00, 2026-10-25T02:30:00+01:00",
    "2026-10-25 03:00:00, 2026-10-25T03:00:00+01:00"
  })
  @DisplayName("SC-PUSH-001 createdAt en ATOM de Paris, heure ambiguë d'octobre à +01:00")
  void createdAtInParis(String stored, String expected) {
    device(704, BOB, fcm("date"), stored);
    assertThat(devices(BOB).get(0).get("createdAt").asString()).isEqualTo(expected);
  }

  @Test
  @DisplayName("SC-PUSH-001 lastSuccessAt renseigné : ATOM de Paris")
  void lastSuccessAt() {
    device(705, BOB, fcm("succes"), "2026-12-01 17:00:00");
    NotifData.exec(
        "UPDATE taskora.push_subscription SET last_success_at = '2026-07-14 08:05:09'"
            + " WHERE id = 705");
    assertThat(devices(BOB).get(0).get("lastSuccessAt").asString())
        .isEqualTo("2026-07-14T08:05:09+02:00");
  }

  @Test
  @DisplayName(
      "SC-PUSH-001 (N-DV-8) tri createdAt décroissant puis id décroissant, ex aequo à la seconde")
  void deterministicOrder() {
    device(711, BOB, fcm("a"), "2026-12-01 10:00:00");
    device(713, BOB, fcm("b"), "2026-12-01 10:00:00");
    device(712, BOB, fcm("c"), "2026-12-01 10:00:00");
    device(714, BOB, fcm("d"), "2026-11-30 10:00:00");
    device(710, BOB, fcm("e"), "2026-12-01 10:00:01");
    assertThat(devices(BOB).valueStream().map(d -> d.get("id").asInt()).toList())
        .containsExactly(710, 713, 712, 711, 714);
  }

  @Test
  @DisplayName("SC-PUSH-001 aucun appareil d'un autre compte dans la liste")
  void onlyMine() {
    device(721, BOB, fcm("bob"), "2026-12-01 10:00:00");
    device(722, ALICE, fcm("alice"), "2026-12-01 10:00:00");
    assertThat(devices(BOB).valueStream().map(d -> d.get("id").asInt()).toList())
        .containsExactly(721);
    assertThat(devices(ALICE).valueStream().map(d -> d.get("id").asInt()).toList())
        .containsExactly(722);
    assertThat(devices(NotifData.CARLA).size()).isZero();
  }

  @Test
  @DisplayName("SC-PUSH-001 réponse conforme au schéma PushConfig du contrat, sans clé ni endpoint")
  void matchesContract() {
    device(731, BOB, fcm("schema"), "2026-12-01 10:00:00");
    Response r = config(BOB);
    assertThat(ContractSchema.violations("PushConfig", jsonOk(r))).isEmpty();
    assertThat(r.asString())
        .doesNotContain(BROWSER.p256dh())
        .doesNotContain(BROWSER.auth())
        .doesNotContain("fcm.googleapis.com")
        .doesNotContain(Sentinels.VAPID.privateKey());
  }
}
