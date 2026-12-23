package com.taskora.notification.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.T3TestBase;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** N-ADR-6 point 2 — sans VAPID : notifications créées, aucune ligne de file. */
@DirtiesContext
class CreateNotificationsUnconfiguredIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of("VAPID_PUBLIC_KEY", () -> "", "VAPID_PRIVATE_KEY", () -> ""));
  }

  @Test
  @DisplayName("SC-NOTIF-002 VAPID non configuré : {created:2}, aucune ligne push_delivery")
  void noQueueWithoutVapid() {
    assertCreated(create(json(requested(BOB, CARLA))), 2);
    assertThat(notifications()).hasSize(2);
    assertThat(deliveries()).isEmpty();
  }
}
