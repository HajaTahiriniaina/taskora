package com.taskora.notification.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-NOTIF-017 — une ligne de file réservée ne livre pas sa charge aux journaux. */
class PushDeliveryMaskingTest {

  @Test
  @DisplayName(
      "SC-NOTIF-017 la représentation textuelle d'une ligne de file masque tout son contenu")
  void deliveryIsMasked() {
    PushDeliveryQueuePort.Delivery delivery =
        new PushDeliveryQueuePort.Delivery(
            41L, 9601L, 77L, "{\"body\":\"texte-sentinelle\"}", 2, Instant.EPOCH);

    assertThat(delivery).hasToString("Delivery[masqué]");
  }
}
