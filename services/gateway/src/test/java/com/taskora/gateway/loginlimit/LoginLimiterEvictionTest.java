package com.taskora.gateway.loginlimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.domain.loginlimit.LoginLimiter;
import com.taskora.gateway.domain.loginlimit.LoginLimiter.Decision;
import com.taskora.gateway.support.MutableClock;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-GW-026 — décision du 23/12 après la revue : un compteur au seuil n'est jamais évincé avant la
 * fin de sa fenêtre ; la mémoire reste bornée.
 */
class LoginLimiterEvictionTest {
  private static final Duration WINDOW = Duration.ofMinutes(15);
  private static final String IP = "203.0.113.7";

  private final MutableClock clock = new MutableClock();

  private LoginLimiter limiter(int perIp, int maxCounters) {
    return new LoginLimiter(clock, new LoginLimiter.Settings(10, perIp, WINDOW, maxCounters));
  }

  private static boolean fail(LoginLimiter limiter, String email, String ip) {
    if (limiter.tryAcquire(email, ip) instanceof Decision.Allowed allowed) {
      allowed.attempt().failed();
      return true;
    }
    return false;
  }

  private static void fill(LoginLimiter limiter, String email) {
    for (int i = 0; i < 10; i++) {
      assertThat(fail(limiter, email, IP)).isTrue();
    }
  }

  @Test
  @DisplayName(
      "SC-GW-026 — 200 000 autres e-mails en échec n'évincent ni le compteur d'une victime au seuil ni le compteur commun")
  void countersAtThresholdSurviveAFlood() {
    LoginLimiter limiter = limiter(0, 50_000);
    fill(limiter, "victim@example.test");
    fill(limiter, "é@example.test");

    for (int i = 0; i < 200_000; i++) {
      clock.advance(Duration.ofMillis(1));
      fail(limiter, "u" + i + "@example.test", IP);
    }

    assertThat(limiter.counters()).isLessThanOrEqualTo(50_000);
    assertThat(fail(limiter, "victim@example.test", IP)).as("victime gardée").isFalse();
    assertThat(fail(limiter, "autre-é@example.test", IP)).as("compteur commun gardé").isFalse();
  }

  @Test
  @DisplayName("SC-GW-026 — fin de la fenêtre : le compteur protégé est libéré, la borne tient")
  void protectionEndsWithTheWindow() {
    LoginLimiter limiter = limiter(0, 100);
    fill(limiter, "victim@example.test");
    for (int i = 0; i < 1_000; i++) {
      fail(limiter, "u" + i + "@example.test", IP);
    }
    clock.advance(WINDOW.minusSeconds(1));
    assertThat(fail(limiter, "victim@example.test", IP)).as("avant la fin").isFalse();

    clock.advance(Duration.ofSeconds(1));
    for (int i = 0; i < 1_000; i++) {
      fail(limiter, "v" + i + "@example.test", IP);
    }

    assertThat(limiter.counters()).isLessThanOrEqualTo(100);
    assertThat(fail(limiter, "victim@example.test", IP)).isTrue();
  }

  @Test
  @DisplayName("SC-GW-026 — dix tentatives en cours (compteur au seuil) : pas d'éviction")
  void pendingCountersAtThresholdAreNotEvicted() {
    LoginLimiter limiter = limiter(0, 100);
    for (int i = 0; i < 10; i++) {
      assertThat(limiter.tryAcquire("victim@example.test", IP))
          .isInstanceOf(Decision.Allowed.class);
    }

    for (int i = 0; i < 1_000; i++) {
      fail(limiter, "u" + i + "@example.test", IP);
    }

    assertThat(limiter.tryAcquire("victim@example.test", IP)).isInstanceOf(Decision.Refused.class);
  }

  @Test
  @DisplayName("SC-GW-026 — un compteur d'IP au seuil n'est pas évincé non plus")
  void ipCounterAtThresholdIsNotEvicted() {
    LoginLimiter limiter = limiter(12, 100);
    for (int i = 0; i < 12; i++) {
      assertThat(fail(limiter, "a" + i + "@example.test", IP)).isTrue();
    }

    for (int i = 0; i < 1_000; i++) {
      fail(limiter, "u" + i + "@example.test", "10.0." + (i / 250) + "." + (i % 250 + 1));
    }

    assertThat(fail(limiter, "nouveau@example.test", IP)).isFalse();
  }

  /**
   * Sort d'une clé nouvelle quand tout est plein de compteurs au seuil : non fixé par la spec, donc
   * non affirmé ici. Seules la borne et la tenue des compteurs protégés le sont.
   */
  @Test
  @DisplayName("SC-GW-026 — tous les compteurs au seuil : la mémoire reste bornée, aucun ne tombe")
  void memoryStaysBoundedWhenEveryCounterIsAtThreshold() {
    LoginLimiter limiter = limiter(0, 100);
    for (int i = 0; i < 100; i++) {
      fill(limiter, "p" + i + "@example.test");
    }

    for (int i = 0; i < 1_000; i++) {
      fail(limiter, "u" + i + "@example.test", IP);
    }

    assertThat(limiter.counters()).isLessThanOrEqualTo(100);
    for (int i = 0; i < 100; i++) {
      assertThat(fail(limiter, "p" + i + "@example.test", IP)).as("protégé " + i).isFalse();
    }
  }
}
