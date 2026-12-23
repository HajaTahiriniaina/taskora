package com.taskora.gateway.loginlimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.domain.loginlimit.LoginLimiter;
import com.taskora.gateway.domain.loginlimit.LoginLimiter.Decision;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** SC-GW-007 et 026 — compteurs E9, horloge injectée. */
class LoginLimiterTest {
  private static final Duration WINDOW = Duration.ofMinutes(15);
  private static final String IP = "203.0.113.7";

  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-12-23T10:00:00Z");

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  private final MutableClock clock = new MutableClock();

  private LoginLimiter limiter(int perEmail, int perIp) {
    return new LoginLimiter(clock, new LoginLimiter.Settings(perEmail, perIp, WINDOW, 50_000));
  }

  private static boolean allowed(LoginLimiter limiter, String email, String ip) {
    Decision decision = limiter.tryAcquire(email, ip);
    if (decision instanceof Decision.Allowed a) {
      a.attempt().failed();
      return true;
    }
    return false;
  }

  private static void fail(LoginLimiter limiter, String email, String ip, int times) {
    for (int i = 0; i < times; i++) {
      assertThat(allowed(limiter, email, ip)).as("échec " + (i + 1)).isTrue();
    }
  }

  private static Duration retryAfter(LoginLimiter limiter, String email, String ip) {
    Decision decision = limiter.tryAcquire(email, ip);
    assertThat(decision).isInstanceOf(Decision.Refused.class);
    return ((Decision.Refused) decision).retryAfter();
  }

  @Test
  @DisplayName(
      "SC-GW-007 — 10 échecs passent, la 11e tentative est refusée jusqu'à la fin de fenêtre")
  void eleventhAttemptIsRefused() {
    LoginLimiter limiter = limiter(10, 0);
    fail(limiter, "jane@example.test", IP, 10);
    clock.advance(Duration.ofMinutes(5));

    assertThat(retryAfter(limiter, "jane@example.test", IP)).isEqualTo(Duration.ofMinutes(10));
    assertThat(allowed(limiter, "john@example.test", IP)).isTrue();
  }

  @Test
  @DisplayName("SC-GW-007 — fenêtre glissante : chaque échec sort 15 min après sa date")
  void windowSlides() {
    LoginLimiter limiter = limiter(10, 0);
    fail(limiter, "jane@example.test", IP, 1);
    clock.advance(Duration.ofMinutes(10));
    fail(limiter, "jane@example.test", IP, 9);

    clock.advance(Duration.ofMinutes(5).minusSeconds(1));
    assertThat(retryAfter(limiter, "jane@example.test", IP)).isEqualTo(Duration.ofSeconds(1));
    clock.advance(Duration.ofSeconds(1));
    assertThat(allowed(limiter, "jane@example.test", IP)).as("le premier échec est sorti").isTrue();
    assertThat(allowed(limiter, "jane@example.test", IP)).as("les neuf autres restent").isFalse();
  }

  @Test
  @DisplayName("SC-GW-007 — un succès remet à zéro le compteur de l'e-mail, pas celui de l'IP")
  void successResetsTheEmailOnly() {
    LoginLimiter limiter = limiter(10, 12);
    fail(limiter, "jane@example.test", IP, 9);

    ((Decision.Allowed) limiter.tryAcquire("jane@example.test", IP)).attempt().succeeded();

    fail(limiter, "jane@example.test", IP, 3);
    assertThat(allowed(limiter, "autre@example.test", IP)).as("IP : 12 échecs").isFalse();
    fail(limiter, "jane@example.test", "198.51.100.1", 7);
    assertThat(allowed(limiter, "jane@example.test", "198.51.100.2")).isFalse();
  }

  @Test
  @DisplayName("SC-GW-026 — seuls les échecs comptent : une place rendue ne compte rien")
  void releasedAttemptsDoNotCount() {
    LoginLimiter limiter = limiter(10, 10);

    for (int i = 0; i < 40; i++) {
      Decision decision = limiter.tryAcquire("jane@example.test", IP);
      assertThat(decision).isInstanceOf(Decision.Allowed.class);
      ((Decision.Allowed) decision).attempt().released();
    }
  }

  @Test
  @DisplayName("SC-GW-026 — une tentative en cours occupe une place")
  void pendingAttemptsHoldASlot() {
    LoginLimiter limiter = limiter(10, 0);
    for (int i = 0; i < 10; i++) {
      assertThat(limiter.tryAcquire("jane@example.test", IP)).isInstanceOf(Decision.Allowed.class);
    }

    assertThat(retryAfter(limiter, "jane@example.test", IP))
        .isGreaterThanOrEqualTo(Duration.ofSeconds(1));
  }

  @ParameterizedTest(name = "[{0}]")
  @CsvSource(
      ignoreLeadingAndTrailingWhitespace = false,
      value = {
        "elodie@example.test,true",
        "ELODIE@EXAMPLE.TEST,true",
        "elodie@example.test   ,true",
        "Élodie@example.test,false",
        "E\u0301lodie@example.test,false",
        "élodie@example.test   ,false"
      })
  @DisplayName(
      "SC-GW-026 — variantes ASCII (casse, espaces) : une clé ; non ASCII : le compteur commun")
  void equivalentEmailsShareACounter(String variant, boolean ascii) {
    LoginLimiter limiter = limiter(10, 0);
    String reference = ascii ? "Elodie@Example.test" : "Élodie@Example.test";
    String otherCounter = ascii ? "Élodie@Example.test" : "elodie@example.test";
    fail(limiter, reference, IP, 10);

    assertThat(allowed(limiter, variant, "198.51.100.9")).isFalse();
    assertThat(allowed(limiter, otherCounter, "198.51.100.9")).as("compteur distinct").isTrue();
  }

  @Test
  @DisplayName("SC-GW-007 — compteur par IP coupé (0) : aucune limite par adresse")
  void ipCounterCanBeOff() {
    LoginLimiter limiter = limiter(10, 0);

    for (int i = 0; i < 100; i++) {
      assertThat(allowed(limiter, "u" + i + "@example.test", IP)).isTrue();
    }
    // Sans e-mail lisible : le compteur commun limite, quelle que soit l'adresse.
    fail(limiter, null, IP, 10);
    assertThat(allowed(limiter, null, "198.51.100.4")).as("compteur commun plein").isFalse();
    assertThat(allowed(limiter, "é@example.test", IP)).as("le même que non ASCII").isFalse();
    assertThat(allowed(limiter, "autre@example.test", IP)).as("ASCII non bloqué").isTrue();
  }

  @Test
  @DisplayName("SC-GW-026 — compteur par IP ; une tentative sans e-mail lisible y compte aussi")
  void ipCounterCountsAcrossEmails() {
    LoginLimiter limiter = limiter(10, 10);
    for (int i = 0; i < 5; i++) {
      assertThat(allowed(limiter, "u" + i + "@example.test", IP)).isTrue();
      assertThat(allowed(limiter, null, IP)).isTrue();
    }

    assertThat(allowed(limiter, "nouveau@example.test", IP)).isFalse();
    assertThat(allowed(limiter, null, IP)).isFalse();
    assertThat(allowed(limiter, "nouveau@example.test", "198.51.100.3")).isTrue();
  }

  @Test
  @DisplayName("SC-GW-026 — IPv6 compté par /64")
  void ipv6IsCountedBySlash64() {
    LoginLimiter limiter = limiter(10, 10);
    for (int i = 0; i < 10; i++) {
      String address = "2001:db8:1:2::" + Integer.toHexString(i + 1);
      assertThat(allowed(limiter, "u" + i + "@example.test", address)).isTrue();
    }

    String same = "2001:0db8:0001:0002:ffff:ffff:ffff:ffff";
    assertThat(allowed(limiter, "v@example.test", same)).isFalse();
    assertThat(allowed(limiter, "v@example.test", "2001:db8:1:3::1")).isTrue();
  }

  @Test
  @DisplayName(
      "SC-GW-026 — 200 000 e-mails : 50 000 compteurs au plus, aucun compteur au seuil évincé")
  void memoryIsBounded() {
    LoginLimiter limiter = limiter(10, 0);
    fail(limiter, "bloque@example.test", IP, 10);
    fail(limiter, "premier@example.test", IP, 9);

    for (int i = 0; i < 200_000; i++) {
      clock.advance(Duration.ofMillis(1));
      allowed(limiter, "u" + i + "@example.test", IP);
    }

    assertThat(limiter.counters()).isLessThanOrEqualTo(50_000);
    // Évincé, donc reparti de zéro : dix échecs passent, et non un seul.
    fail(limiter, "premier@example.test", IP, 10);
    assertThat(allowed(limiter, "bloque@example.test", IP)).as("au seuil, gardé").isFalse();
    fail(limiter, "u199999@example.test", IP, 9);
    assertThat(allowed(limiter, "u199999@example.test", IP)).as("récent gardé").isFalse();
  }

  @Test
  @DisplayName(
      "SC-GW-026 — tous les compteurs au seuil : refus, Retry-After jusqu'à la première expiration")
  void newAttemptIsRefusedWhenEveryCounterIsAtThreshold() {
    LoginLimiter limiter = new LoginLimiter(clock, new LoginLimiter.Settings(10, 0, WINDOW, 3));
    for (int i = 0; i < 3; i++) {
      fail(limiter, "p" + i + "@example.test", IP, 10);
      clock.advance(Duration.ofMinutes(1));
    }
    clock.advance(Duration.ofMinutes(2));
    // Le premier à expirer est aussi le dernier sollicité : l'ordre d'usage ne donne pas le délai.
    assertThat(allowed(limiter, "p0@example.test", IP)).isFalse();

    assertThat(retryAfter(limiter, "nouveau@example.test", IP)).isEqualTo(Duration.ofMinutes(10));
    assertThat(limiter.counters()).isEqualTo(3);

    clock.advance(Duration.ofMinutes(10).minusSeconds(1));
    assertThat(retryAfter(limiter, "nouveau@example.test", IP)).isEqualTo(Duration.ofSeconds(1));
    clock.advance(Duration.ofSeconds(1));
    assertThat(allowed(limiter, "nouveau@example.test", IP)).as("une place s'est libérée").isTrue();
  }

  @Test
  @DisplayName("SC-GW-025 — vider les compteurs lève les refus")
  void clearEmptiesCounters() {
    LoginLimiter limiter = limiter(10, 10);
    fail(limiter, "jane@example.test", IP, 10);

    limiter.clear();

    assertThat(limiter.counters()).isZero();
    assertThat(allowed(limiter, "jane@example.test", IP)).isTrue();
  }

  @RepeatedTest(20)
  @DisplayName("SC-GW-026 — 50 tentatives simultanées pour un même e-mail : 10 places au plus")
  void fiftyConcurrentAttemptsGetTenSlots() throws Exception {
    LoginLimiter limiter = limiter(10, 0);
    CountDownLatch go = new CountDownLatch(1);
    try (ExecutorService pool = Executors.newFixedThreadPool(50)) {
      List<Future<Boolean>> results = new ArrayList<>();
      for (int i = 0; i < 50; i++) {
        results.add(
            pool.submit(() -> {
              go.await();
              return limiter.tryAcquire("jane@example.test", IP) instanceof Decision.Allowed;
            }));
      }
      go.countDown();
      int granted = 0;
      for (Future<Boolean> result : results) {
        granted += result.get() ? 1 : 0;
      }

      assertThat(granted).isEqualTo(10);
    }
  }
}
