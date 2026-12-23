package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.taskora.notification.application.port.in.DeliverPendingPushUseCase;
import com.taskora.notification.support.NotifData;
import com.taskora.notification.support.PushT2TestConfig;
import com.taskora.notification.support.T3TestBase;
import io.restassured.response.Response;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** SC-NOTIF-034 (critique, sécurité) — un nouvel essai relit l'abonnement par id ET user_id. */
class PushRetryOwnershipIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private long pendingRetry(int subscriptionId) {
    Instant now = Instant.now();
    return delivery(
        BOB,
        subscriptionId,
        "{\"body\":\"de Bob\"}",
        "PENDING",
        1,
        now.minusSeconds(1),
        now.minusSeconds(61),
        now.plusSeconds(3_600));
  }

  private void relay() {
    context.getBean(DeliverPendingPushUseCase.class).deliverDue();
  }

  @Test
  @DisplayName("SC-NOTIF-034 navigateur réabonné par Alice (même ligne) : aucune requête, DONE")
  void reattachedToAlice() {
    device(9801, BOB, fcm("navigateur"));
    long id = pendingRetry(9801);
    Response r =
        http()
            .header("Authorization", "Bearer " + NotifData.token(ALICE))
            .contentType("application/json")
            .body(
                json(Map.of(
                        "endpoint", fcm("navigateur"),
                        "keys", Map.of("p256dh", BROWSER.p256dh(), "auth", BROWSER.auth())))
                    .getBytes(StandardCharsets.UTF_8))
            .post("/api/push/subscriptions");
    assertThat(r.statusCode()).as(r.asString()).isEqualTo(201);
    assertThat(r.jsonPath().getInt("id")).as("même ligne").isEqualTo(9801);
    stub(201);

    relay();

    assertThat(pushRequests()).isEmpty();
    assertThat(row(id).get("status")).isEqualTo("DONE");
    assertThat(deviceExists(9801)).isTrue();
  }

  @Test
  @DisplayName(
      "SC-NOTIF-034 abonnement disparu : aucune requête, DONE, l'autre appareil n'est pas visé")
  void removedSubscription() {
    device(9802, BOB, fcm("autre"));
    long id = pendingRetry(9801);
    stub(201);

    relay();

    assertThat(pushRequests()).isEmpty();
    assertThat(row(id).get("status")).isEqualTo("DONE");
  }

  @Test
  @DisplayName("SC-NOTIF-034 témoin : même propriétaire, une seule requête, au seul appareil visé")
  void sameOwner() {
    PushT2TestConfig.reset();
    device(9801, BOB, fcm("vise"));
    device(9802, BOB, fcm("autre"));
    long id = pendingRetry(9801);
    stub(201);

    relay();

    assertThat(pushRequests()).extracting(LoggedRequest::getUrl).containsExactly("/fcm/send/vise");
    assertThat(row(id).get("status")).isEqualTo("DONE");
  }
}
