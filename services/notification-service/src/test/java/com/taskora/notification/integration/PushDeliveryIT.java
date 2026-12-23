package com.taskora.notification.integration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.PushT2TestConfig;
import com.taskora.notification.support.T3TestBase;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-028, 031, SC-PUSH-005, 006 — résultats d'envoi, nouveaux essais, 24 h. */
class PushDeliveryIT extends T3TestBase {
  private static final String PAYLOAD =
      "{\"title\":\"Tableau Alpha\",\"body\":\"é /\",\"url\":\"/boards/9601\",\"tag\":\"card_due\",\"type\":\"card_due\"}";

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  @BeforeEach
  void freeze() {
    PushT2TestConfig.freezeAt(NOW);
  }

  private int relay() {
    return context.getBean(DeliverPendingPushUseCase.class).deliverDue();
  }

  private static List<Map<String, Object>> childrenOf(long mother) {
    return deliveries().stream().filter(r -> ((Number) r.get("id")).longValue() != mother).toList();
  }

  private static int number(Object value) {
    return ((Number) value).intValue();
  }

  @Test
  @DisplayName(
      "SC-PUSH-006 la bannière déchiffrée est la charge exacte, TTL 86400, ligne DONE, succès daté")
  void delivered() {
    device(9801, BOB, fcm("a"));
    long id = due(BOB, null, PAYLOAD);
    stub(201);

    assertThat(relay()).isEqualTo(1);

    LoggedRequest request = pushRequests().getFirst();
    assertThat(pushRequests()).hasSize(1);
    assertThat(banner(request)).isEqualTo(PAYLOAD);
    assertThat(request.getHeader("TTL")).isEqualTo("86400");
    assertThat(request.getHeader("Urgency")).isEqualTo("normal");
    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(childrenOf(id)).isEmpty();
    assertThat(
            NotificationDatabase.query(
                    "SELECT DATE_FORMAT(last_success_at, '%Y-%m-%d %H:%i:%s') AS d"
                        + " FROM taskora.push_subscription WHERE id = 9801")
                .getFirst()
                .get("d"))
        .isEqualTo("2026-12-20 11:15:30");
  }

  @Test
  @DisplayName("SC-NOTIF-028 destinataire sans abonnement : DONE, aucune requête")
  void noSubscription() {
    long id = due(BOB, null, PAYLOAD);

    relay();

    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(pushRequests()).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {404, 410})
  @DisplayName("SC-PUSH-005 abonnement expiré : supprimé, ligne DONE, aucun nouvel essai")
  void expiredSubscription(int status) {
    device(9801, BOB, fcm("a"));
    long id = due(BOB, null, PAYLOAD);
    stub(status);

    relay();

    assertThat(deviceExists(9801)).isFalse();
    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(childrenOf(id)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-031 abonnement supprimé par Symfony pendant l'envoi puis 410 : sans erreur")
  void removedBySymfonyMeanwhile() {
    device(9801, BOB, fcm("a"));
    long id = due(BOB, null, PAYLOAD);
    stub(410);
    PushT2TestConfig.beforeNextSend(() -> NotifData.exec("DELETE FROM taskora.push_subscription"));

    relay();

    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(childrenOf(id)).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-028 503 sur un de deux appareils : mère DONE, fille ciblée à +1 min, last_error"
          + " sans endpoint")
  void retryableCreatesTargetedChild() {
    device(9801, BOB, fcm("chemin-secret-ok"));
    device(9802, BOB, endpoint(PushServiceSimulator.APPLE, "chemin-secret-503"));
    long id = due(BOB, null, PAYLOAD);
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching(".*-ok")).willReturn(aResponse().withStatus(201)));
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching(".*-503")).willReturn(aResponse().withStatus(503)));

    relay();

    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(childrenOf(id))
        .singleElement()
        .satisfies(child -> {
          assertThat(child.get("status")).isEqualTo("PENDING");
          assertThat(child.get("subscription_id")).isEqualTo(9802);
          assertThat(child.get("user_id")).isEqualTo(BOB);
          assertThat(child.get("payload")).isEqualTo(PAYLOAD);
          assertThat(number(child.get("attempts"))).isEqualTo(1);
          assertThat(utc(child.get("available_at"))).isEqualTo(NOW.plusSeconds(60));
          assertThat(utc(child.get("expires_at"))).isEqualTo(NOW.plusSeconds(86_400));
          assertThat((String) child.get("last_error"))
              .contains("503")
              .contains(PushServiceSimulator.APPLE)
              .doesNotContain("chemin-secret");
        });
  }

  @Test
  @DisplayName(
      "SC-NOTIF-028 ligne ciblée : replanifiée sur place à +5 puis +15 min, TTL restant, puis FAILED")
  void backoffOnTargetedRow() {
    device(9801, BOB, fcm("a"));
    long id = delivery(BOB, 9801, PAYLOAD, "PENDING", 1, NOW, NOW, NOW.plusSeconds(86_400));
    stub(503);

    relay();
    assertThat(number(row(id).get("attempts"))).isEqualTo(2);
    assertThat(utc(row(id).get("available_at"))).isEqualTo(NOW.plusSeconds(300));

    PushT2TestConfig.freezeAt(NOW.plusSeconds(301));
    relay();
    assertThat(number(row(id).get("attempts"))).isEqualTo(3);
    assertThat(utc(row(id).get("available_at"))).isEqualTo(NOW.plusSeconds(301 + 900));
    assertThat(pushRequests())
        .extracting(r -> r.getHeader("TTL"))
        .contains(String.valueOf(86_400 - 301));

    PushT2TestConfig.freezeAt(NOW.plusSeconds(1_300));
    relay();
    assertThat(row(id).get("status")).isEqualTo("FAILED");
    assertThat(deliveries()).hasSize(1);
    assertThat(pushRequests()).hasSize(3);
  }

  @Test
  @DisplayName("SC-NOTIF-028 429 avec Retry-After de 3600 s : prochain essai à +1 h")
  void retryAfter() {
    device(9801, BOB, fcm("a"));
    long id = due(BOB, null, PAYLOAD);
    PushServiceSimulator.SERVER.stubFor(
        post(urlPathMatching(".*"))
            .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "3600")));

    relay();

    assertThat(childrenOf(id))
        .singleElement()
        .satisfies(
            c -> assertThat(utc(c.get("available_at"))).isEqualTo(NOW.plus(Duration.ofHours(1))));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(ints = {400, 401, 403, 413})
  @DisplayName(
      "SC-NOTIF-028 refus définitif : une fille FAILED avec code et hôte, abonnement conservé")
  void permanentFailure(int status) {
    device(9801, BOB, fcm("chemin-secret"));
    long id = due(BOB, null, PAYLOAD);
    stub(status);

    relay();

    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(childrenOf(id))
        .singleElement()
        .satisfies(c -> {
          assertThat(c.get("status")).isEqualTo("FAILED");
          assertThat(c.get("subscription_id")).isEqualTo(9801);
          assertThat((String) c.get("last_error"))
              .contains(String.valueOf(status))
              .contains(PushServiceSimulator.FCM)
              .doesNotContain("chemin-secret");
        });
    assertThat(deviceExists(9801)).isTrue();
  }

  @Test
  @DisplayName("SC-NOTIF-028 ligne de plus de 24 h : FAILED sans envoi")
  void expiredRow() {
    device(9801, BOB, fcm("a"));
    long id =
        delivery(
            BOB,
            null,
            PAYLOAD,
            "PENDING",
            0,
            NOW.minusSeconds(1),
            NOW.minusSeconds(86_401),
            NOW.minusSeconds(1));
    stub(201);

    relay();

    assertThat(row(id).get("status")).isEqualTo("FAILED");
    assertThat(pushRequests()).isEmpty();
  }

  @Test
  @DisplayName("SC-NOTIF-028 nouvel essai qui tomberait après 24 h : FAILED, pas de PENDING")
  void retryBeyondExpiry() {
    device(9801, BOB, fcm("a"));
    long id =
        delivery(
            BOB, 9801, PAYLOAD, "PENDING", 1, NOW, NOW.minusSeconds(86_340), NOW.plusSeconds(60));
    stub(503);

    relay();

    assertThat(row(id).get("status")).isEqualTo("FAILED");
    assertThat(deliveries()).hasSize(1);
  }
}
