package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushConfiguredTestBase;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.VapidJwt;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * SC-PUSH-010 (critique) — abonnement créé avant la migration, écrit comme Symfony (SQL direct) et
 * clés VAPID conservées : il est listé et reçoit la bannière sans se réabonner.
 */
class PushKeysReuseIT extends PushConfiguredTestBase {
  private static final String ENDPOINT = fcm("avant-migration");

  @BeforeEach
  void symfonyRow() {
    NotifData.exec(
        "INSERT INTO taskora.push_subscription (kind, endpoint, endpoint_hash, p256dh, auth, device,"
            + " created_at, last_success_at, user_id) VALUES ('web', "
            + NotifData.lit(ENDPOINT)
            + ", '"
            + sha256(ENDPOINT)
            + "', "
            + NotifData.lit(BROWSER.p256dh())
            + ", "
            + NotifData.lit(BROWSER.auth())
            + ", 'Chrome sur Mac', '2026-06-15 14:30:00', NULL, "
            + BOB
            + ")");
  }

  @Test
  @DisplayName("SC-PUSH-010 un abonnement écrit par Symfony est listé, avec sa date de Paris")
  void listed() {
    JsonNode devices = jsonOk(config(BOB)).get("devices");
    assertThat(devices.size()).isEqualTo(1);
    assertThat(devices.get(0).get("device").asString()).isEqualTo("Chrome sur Mac");
    assertThat(devices.get(0).get("endpointHash").asString()).isEqualTo(sha256(ENDPOINT));
    assertThat(devices.get(0).get("createdAt").asString()).isEqualTo("2026-06-15T14:30:00+02:00");
  }

  @Test
  @DisplayName(
      "SC-PUSH-010 publicKey rendue octet pour octet telle que configurée, sans normalisation")
  void publicKeyUnchanged() {
    String served = jsonOk(config(BOB)).get("publicKey").asString();
    assertThat(served.getBytes(StandardCharsets.UTF_8))
        .isEqualTo(Sentinels.VAPID.publicKey().getBytes(StandardCharsets.UTF_8));
  }

  @Test
  @DisplayName(
      "SC-PUSH-010 test push sur l'abonnement d'avant migration : 200, bannière déchiffrée avec les"
          + " clés d'origine, signée par la paire conservée, last_success_at posé")
  void delivered() {
    stub(201);
    assertThat(jsonOk(test(BOB, ENDPOINT)).get("sent").asBoolean()).isTrue();
    assertThat(pushRequests()).hasSize(1);
    var request = pushRequests().getFirst();
    VapidJwt jwt = VapidJwt.parse(request.getHeader("Authorization"));
    assertThat(jwt.k()).isEqualTo(Sentinels.VAPID.publicKey());
    assertThat(jwt.verifies(Sentinels.VAPID.publicKey())).isTrue();
    JsonNode banner =
        JSON.readTree(
            new String(BROWSER.decrypt(request.getBody()).payload(), StandardCharsets.UTF_8));
    assertThat(banner.get("title").asString()).isEqualTo("Taskora");
    assertThat(banner.get("body").asString())
        .isEqualTo("Les notifications sont activées sur cet appareil 🎉");
    assertThat(banner.get("url").asString()).isEqualTo("/profile");
    assertThat(banner.get("tag").asString()).isEqualTo("test");
    assertThat(rows()).hasSize(1);
    assertThat(rows().getFirst().get("last_success_at")).isNotNull();
  }
}
