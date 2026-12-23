package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.PushT2TestConfig;
import com.taskora.notification.support.T3Probe;
import com.taskora.notification.support.T3TestBase;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-033 (critique) — bail, jeton, concurrence, échéance de 17 s, aucune connexion tenue. */
class PushRelayLeaseIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  @BeforeEach
  void freeze() {
    PushT2TestConfig.freezeAt(NOW);
  }

  private DeliverPendingPushUseCase relay() {
    return context.getBean(DeliverPendingPushUseCase.class);
  }

  private void drain() {
    while (relay().deliverDue() > 0) {
      // lot suivant
    }
  }

  @Test
  @DisplayName(
      "SC-NOTIF-033 lot de 50 ; deux relais, 120 lignes dues : un envoi par ligne, tout DONE")
  void twoRelays() throws Exception {
    device(9801, BOB, fcm("a"));
    for (int i = 0; i < 120; i++) {
      due(BOB, null, "{\"n\":" + i + "}");
    }
    stub(201);

    assertThat(relay().deliverDue()).isEqualTo(50);
    CompletableFuture<Void> first = CompletableFuture.runAsync(this::drain);
    CompletableFuture<Void> second = CompletableFuture.runAsync(this::drain);
    CompletableFuture.allOf(first, second).get(120, TimeUnit.SECONDS);

    assertThat(pushRequests()).hasSize(120);
    assertThat(pushRequests().stream().map(T3TestBase::banner).distinct()).hasSize(120);
    assertThat(deliveries()).extracting(r -> r.get("status")).containsOnly("DONE");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-033 pendant l'envoi : ligne PENDING réservée 30 s, ignorée d'un autre relais, aucune"
          + " connexion JDBC tenue")
  void leaseDuringSend() {
    device(9801, BOB, fcm("a"));
    long id = due(BOB, null, "{}");
    stub(201);
    AtomicReference<Map<String, Object>> during = new AtomicReference<>();
    AtomicReference<Integer> other = new AtomicReference<>();
    PushT2TestConfig.beforeNextSend(() -> {
      during.set(row(id));
      other.set(relay().deliverDue());
    });

    relay().deliverDue();

    assertThat(during.get().get("status")).isEqualTo("PENDING");
    assertThat(utc(during.get().get("available_at"))).isEqualTo(NOW.plusSeconds(30));
    assertThat(other.get()).isZero();
    assertThat(pushRequests()).hasSize(1);
    assertThat(T3Probe.openConnectionsAtSend()).containsExactly(0);
  }

  @Test
  @DisplayName("SC-NOTIF-033 ligne réservée par un relais arrêté : repart après 30 s, pas avant")
  void abandonedClaim() {
    device(9801, BOB, fcm("a"));
    long id =
        delivery(BOB, null, "{}", "PENDING", 0, NOW.plusSeconds(30), NOW, NOW.plusSeconds(86_400));
    stub(201);

    PushT2TestConfig.freezeAt(NOW.plusSeconds(29));
    assertThat(relay().deliverDue()).isZero();
    PushT2TestConfig.freezeAt(NOW.plusSeconds(31));
    assertThat(relay().deliverDue()).isEqualTo(1);

    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(pushRequests()).hasSize(1);
  }

  @Test
  @DisplayName("SC-NOTIF-033 jeton périmé : la finalisation n'écrit ni la mère ni de fille")
  void staleToken() {
    device(9801, BOB, fcm("a"));
    long id = due(BOB, null, "{}");
    stub(503);
    Instant stolen = NOW.plusSeconds(45);
    PushT2TestConfig.beforeNextSend(() ->
        NotifData.exec(
            "UPDATE notification.push_delivery SET available_at = "
                + sql(stolen)
                + " WHERE id = "
                + id));

    relay().deliverDue();

    assertThat(deliveries()).hasSize(1);
    assertThat(row(id).get("status")).isEqualTo("PENDING");
    assertThat(utc(row(id).get("available_at"))).isEqualTo(stolen);
    assertThat(((Number) row(id).get("attempts")).intValue()).isZero();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-033 aucun envoi ne commence plus de 17 s après la réservation : le reste devient des"
          + " filles dues tout de suite, attempts inchangé")
  void noSendAfterSeventeenSeconds() {
    String[] hosts = {
      PushServiceSimulator.FCM, PushServiceSimulator.APPLE, PushServiceSimulator.WINDOWS
    };
    for (int i = 0; i < 20; i++) {
      device(9801 + i, BOB, endpoint(hosts[i % 3], "d" + i));
    }
    long id = due(BOB, null, "{}");
    stubSlow(201, 500);
    Instant late = NOW.plusSeconds(18);
    PushT2TestConfig.beforeNextSend(() -> PushT2TestConfig.freezeAt(late));

    relay().deliverDue();

    int sent = pushRequests().size();
    assertThat(sent).isBetween(1, 6);
    assertThat(row(id).get("status")).isEqualTo("DONE");
    List<Map<String, Object>> children =
        deliveries().stream().filter(r -> ((Number) r.get("id")).longValue() != id).toList();
    assertThat(children)
        .hasSize(20 - sent)
        .allSatisfy(c -> {
          assertThat(c.get("status")).isEqualTo("PENDING");
          assertThat(c.get("subscription_id")).isNotNull();
          assertThat(((Number) c.get("attempts")).intValue()).isZero();
          assertThat(utc(c.get("available_at"))).isBeforeOrEqualTo(late);
        });
    assertThat(children).extracting(c -> c.get("subscription_id")).doesNotHaveDuplicates();
  }
}
