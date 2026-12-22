package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.application.port.in.PurgePushDeliveriesUseCase;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.PushServiceSimulator;
import com.taskora.notification.support.T3Probe;
import com.taskora.notification.support.T3TestBase;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-040 (important) — purge sous verrou, six envois de file au plus. */
class PushPurgeIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private PurgePushDeliveriesUseCase purge() {
    return context.getBean(PurgePushDeliveriesUseCase.class);
  }

  private static long aged(String status, int days) {
    Instant then = Instant.now().minus(Duration.ofDays(days));
    return delivery(BOB, null, "{}", status, 0, then, then, then.plusSeconds(86_400));
  }

  private static List<Long> ids() {
    return deliveries().stream().map(r -> ((Number) r.get("id")).longValue()).toList();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-040 deux instances : seules les DONE et FAILED de plus de 7 jours partent, sous le"
          + " verrou push-delivery-purge")
  void purgesOldFinishedRows() throws Exception {
    List<Long> kept = new ArrayList<>();
    aged("DONE", 8);
    aged("FAILED", 8);
    kept.add(aged("PENDING", 8));
    kept.add(aged("DONE", 6));
    kept.add(aged("FAILED", 6));
    kept.add(aged("PENDING", 6));
    PurgePushDeliveriesUseCase useCase = purge();

    CompletableFuture<Integer> first = CompletableFuture.supplyAsync(useCase::purge);
    CompletableFuture<Integer> second = CompletableFuture.supplyAsync(useCase::purge);

    assertThat(first.get(30, TimeUnit.SECONDS) + second.get(30, TimeUnit.SECONDS)).isEqualTo(2);
    assertThat(ids()).containsExactlyElementsOf(kept);
    assertThat(
            NotificationDatabase.count(
                "SELECT COUNT(*) FROM notification.scheduler_lock WHERE name = ?",
                "push-delivery-purge"))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("SC-NOTIF-040 verrou tenu par une autre instance : aucune suppression")
  void lockHeld() {
    long old = aged("DONE", 8);
    NotifData.exec(
        "INSERT INTO notification.scheduler_lock (name, lock_until, locked_at, locked_by) VALUES"
            + " ('push-delivery-purge', UTC_TIMESTAMP(6) + INTERVAL 1 HOUR, UTC_TIMESTAMP(6), 'autre')");

    assertThat(purge().purge()).isZero();
    assertThat(ids()).containsExactly(old);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-040 vingt envois de file lents : 6 au plus en cours ; la notification de test part"
          + " sans attendre la file")
  void reservedPlacesForTest() throws Exception {
    String[] hosts = {
      PushServiceSimulator.FCM, PushServiceSimulator.APPLE, PushServiceSimulator.WINDOWS
    };
    for (int i = 0; i < 20; i++) {
      device(9801 + i, BOB, endpoint(hosts[i % 3], "file-" + i));
    }
    device(9900, ALICE, fcm("test-alice"));
    Instant now = Instant.now();
    delivery(BOB, null, "{}", "PENDING", 0, now.minusSeconds(1), now, now.plusSeconds(3_600));
    stubSlow(201, 2_000);
    PushServiceSimulator.SERVER.stubFor(
        com.github.tomakehurst.wiremock.client.WireMock.post(
                com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo(
                    "/fcm/send/test-alice"))
            .atPriority(1)
            .willReturn(
                com.github.tomakehurst.wiremock.client.WireMock.aResponse().withStatus(201)));
    DeliverPendingPushUseCase relay = context.getBean(DeliverPendingPushUseCase.class);

    CompletableFuture<Integer> queue = CompletableFuture.supplyAsync(relay::deliverDue);
    Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> pushRequests().size() >= 6);
    long start = System.nanoTime();
    Response test =
        http()
            .header("Authorization", "Bearer " + NotifData.token(ALICE))
            .contentType("application/json")
            .body(json(Map.of("endpoint", fcm("test-alice"))).getBytes(StandardCharsets.UTF_8))
            .post("/api/push/test");

    assertThat(test.statusCode()).as(test.asString()).isLessThan(300);
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1_500));
    queue.get(60, TimeUnit.SECONDS);
    // La sonde compte aussi l'envoi de test : 6 de file, plus lui.
    assertThat(T3Probe.maxInFlight()).isBetween(6, 7);
  }

  @Test
  @DisplayName("SC-NOTIF-040 maximum mesuré des envois de file : exactement 6")
  void sixAtMost() {
    String[] hosts = {
      PushServiceSimulator.FCM, PushServiceSimulator.APPLE, PushServiceSimulator.WINDOWS
    };
    for (int i = 0; i < 20; i++) {
      device(9801 + i, BOB, endpoint(hosts[i % 3], "file-" + i));
    }
    Instant now = Instant.now();
    for (int i = 0; i < 20; i++) {
      delivery(BOB, 9801 + i, "{}", "PENDING", 0, now.minusSeconds(1), now, now.plusSeconds(3_600));
    }
    stubSlow(201, 500);

    context.getBean(DeliverPendingPushUseCase.class).deliverDue();

    assertThat(pushRequests()).hasSize(20);
    assertThat(T3Probe.maxInFlight()).isEqualTo(6);
  }
}
