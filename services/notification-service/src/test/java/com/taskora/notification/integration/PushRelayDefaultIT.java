package com.taskora.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.support.ChildJvm;
import com.taskora.notification.support.Jwt;
import com.taskora.notification.support.NotificationDatabase;
import com.taskora.notification.support.Sentinels;
import com.taskora.notification.support.T3TestBase;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * N-ADR-13 point 8 — {@code NOTIFICATION_PUSH_RELAY_ENABLED}, défaut {@code true}, vérifié dans une
 * JVM fille. L'endpoint est hors liste blanche : aucun appel réseau.
 */
@DirtiesContext
class PushRelayDefaultIT extends T3TestBase {

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry r) {
    registerT3(r, Map.of());
  }

  private long dueNowOnForbiddenHost() {
    device(9801, BOB, "https://hors-liste.exemple.test/push");
    Instant now = Instant.now();
    return delivery(
        BOB,
        null,
        "{}",
        "PENDING",
        0,
        now.minusSeconds(5),
        now.minusSeconds(5),
        now.plusSeconds(3_600));
  }

  private static ChildJvm.Result serve(String relayEnabled) {
    Map<String, String> env = Sentinels.baseEnv();
    env.put("NOTIFICATION_DB_URL", NotificationDatabase.jdbcUrl("taskora"));
    env.put("NOTIFICATION_DB_PASSWORD", NotificationDatabase.NOTIFICATION_PASSWORD);
    env.put("JWT_PUBLIC_KEY_PATH", Jwt.publicKeyPath());
    if (relayEnabled != null) {
      env.put("NOTIFICATION_PUSH_RELAY_ENABLED", relayEnabled);
    }
    return ChildJvm.run(env, 30);
  }

  @Test
  @DisplayName("SC-NOTIF-033 sans la variable, le service démarré fait tourner le relais")
  void enabledByDefault() {
    long id = dueNowOnForbiddenHost();

    ChildJvm.Result r = serve(null);

    assertThat(r.timedOut()).as("le service reste démarré : %s", r.output()).isTrue();
    assertThat(row(id).get("status")).as(r.output()).isEqualTo("DONE");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-035 NOTIFICATION_PUSH_RELAY_ENABLED=false : aucune ligne traitée (témoin du défaut)")
  void disabled() {
    long id = dueNowOnForbiddenHost();

    ChildJvm.Result r = serve("false");

    assertThat(r.timedOut()).as(r.output()).isTrue();
    assertThat(row(id).get("status")).isEqualTo("PENDING");
  }
}
