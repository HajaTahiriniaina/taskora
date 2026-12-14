package com.taskora.notification.domain.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** SC-NOTIF-014 — suite à donner à chaque résultat d'envoi (N-ADR-6 point 4). */
class PushRetryPolicyTest {
  private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
  private static final Instant EXPIRES = NOW.plus(Duration.ofHours(24));

  private static PushRetryPolicy.Decision decide(PushResult result, int retries) {
    return PushRetryPolicy.decide(result, retries, NOW, EXPIRES, Optional.empty());
  }

  static Stream<PushResult> retryable() {
    return Stream.of(
        new PushResult.Refused(429),
        new PushResult.Refused(500),
        new PushResult.Refused(502),
        new PushResult.Refused(503),
        new PushResult.Failure(PushResult.FailureKind.TIMEOUT),
        new PushResult.Failure(PushResult.FailureKind.CONNECT),
        new PushResult.Failure(PushResult.FailureKind.IO),
        new PushResult.Failure(PushResult.FailureKind.TLS));
  }

  @ParameterizedTest
  @MethodSource("retryable")
  @DisplayName("SC-NOTIF-014 429, 5xx et pannes : +1, +5, +15 minutes puis abandon")
  void backoff(PushResult result) {
    assertThat(decide(result, 0))
        .isEqualTo(new PushRetryPolicy.Retry(NOW.plus(Duration.ofMinutes(1))));
    assertThat(decide(result, 1))
        .isEqualTo(new PushRetryPolicy.Retry(NOW.plus(Duration.ofMinutes(5))));
    assertThat(decide(result, 2))
        .isEqualTo(new PushRetryPolicy.Retry(NOW.plus(Duration.ofMinutes(15))));
    assertThat(decide(result, 3)).isEqualTo(new PushRetryPolicy.Abandoned());
  }

  static Stream<PushResult> definitive() {
    return Stream.of(
        new PushResult.Refused(301),
        new PushResult.Refused(400),
        new PushResult.Refused(401),
        new PushResult.Refused(403),
        new PushResult.Refused(413),
        new PushResult.Failure(PushResult.FailureKind.NOT_ALLOWED),
        new PushResult.Failure(PushResult.FailureKind.BLOCKED_ADDRESS),
        new PushResult.Failure(PushResult.FailureKind.INVALID_SUBSCRIPTION));
  }

  @ParameterizedTest
  @MethodSource("definitive")
  @DisplayName("SC-NOTIF-014 autres refus et pannes définitives : aucun nouvel essai")
  void abandoned(PushResult result) {
    assertThat(decide(result, 0)).isEqualTo(new PushRetryPolicy.Abandoned());
  }

  @Test
  @DisplayName("SC-NOTIF-014 succès et abonnement expiré : rien à rejouer")
  void completed() {
    assertThat(decide(new PushResult.Delivered(), 0)).isEqualTo(new PushRetryPolicy.Completed());
    assertThat(decide(new PushResult.Expired(404), 0)).isEqualTo(new PushRetryPolicy.Completed());
    assertThat(decide(new PushResult.Expired(410), 2)).isEqualTo(new PushRetryPolicy.Completed());
  }

  @Test
  @DisplayName("SC-NOTIF-014 aucun essai après la fin de validité")
  void neverAfterExpiry() {
    assertThat(
            PushRetryPolicy.decide(
                new PushResult.Refused(500), 0, NOW, NOW.plusSeconds(30), Optional.empty()))
        .isEqualTo(new PushRetryPolicy.Abandoned());
  }

  @Test
  @DisplayName("SC-NOTIF-014 Retry-After d'une 429 respecté avant la fin de validité")
  void retryAfter() {
    assertThat(
            PushRetryPolicy.decide(
                new PushResult.Refused(429), 0, NOW, EXPIRES, Optional.of(Duration.ofMinutes(10))))
        .isEqualTo(new PushRetryPolicy.Retry(NOW.plus(Duration.ofMinutes(10))));
  }

  @ParameterizedTest(name = "essai {0}, {1} s écoulées → TTL {2}")
  @CsvSource({"0, 0, 86400", "1, 60, 86340", "3, 86399, 1", "2, 86500, 1"})
  @DisplayName("SC-NOTIF-014 TTL : 86 400 au premier essai, puis le temps restant, au moins 1")
  void ttl(int retries, long elapsed, long expected) {
    assertThat(PushRetryPolicy.ttlSeconds(retries, NOW.plusSeconds(elapsed), EXPIRES))
        .isEqualTo(expected);
  }
}
