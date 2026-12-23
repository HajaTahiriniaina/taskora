package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.T3TestBase;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * SC-NOTIF-028 — relais actif : la réponse n'attend pas le service push ; des lignes validées et
 * non envoyées (processus arrêté) repartent ; le relais est actif par défaut.
 */
@DirtiesContext
class PushRestartIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of("notification.push.relay.enabled", () -> "true"));
  }

  @Test
  @DisplayName("SC-NOTIF-028 la réponse n'attend pas le service push ; la bannière part ensuite")
  void responseDoesNotWait() {
    device(9801, BOB, fcm("a"));
    stubSlow(201, 6_000);
    long start = System.nanoTime();

    Response r = create(json(requested(BOB)));

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    assertCreated(r, 1);
    Awaitility.await()
        .atMost(Duration.ofSeconds(20))
        .untilAsserted(() -> {
          assertThat(pushRequests()).hasSize(1);
          assertThat(deliveries()).extracting(d -> d.get("status")).containsExactly("DONE");
        });
  }

  @Test
  @DisplayName("SC-NOTIF-028 ligne validée avant l'arrêt, jamais réveillée : reprise par le relais")
  void resumedByScheduledRelay() {
    device(9801, BOB, fcm("a"));
    stub(201);
    Instant now = Instant.now();
    delivery(
        BOB,
        null,
        "{}",
        "PENDING",
        0,
        now.minusSeconds(5),
        now.minusSeconds(5),
        now.plusSeconds(3_600));

    Awaitility.await()
        .atMost(Duration.ofSeconds(15))
        .untilAsserted(() ->
            assertThat(deliveries()).extracting(d -> d.get("status")).containsExactly("DONE"));
    assertThat(pushRequests()).hasSize(1);
  }
}
