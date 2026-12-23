package com.taskora.gateway.loginlimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.gateway.domain.loginlimit.LoginLimiter;
import com.taskora.gateway.domain.loginlimit.LoginLimiter.Decision;
import com.taskora.gateway.support.MutableClock;
import java.time.Duration;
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
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-GW-026 — décision du 23/12 après la revue (B1) : tout e-mail contenant un caractère hors ASCII
 * imprimable (U+0020 à U+007E) compte dans UN SEUL compteur commun ; un e-mail ASCII garde sa clé.
 */
class LoginLimiterCommonCounterTest {
  private static final String IP = "203.0.113.7";
  private static final String VICTIM = "victim@example.test";

  private final MutableClock clock = new MutableClock();
  private final LoginLimiter limiter =
      new LoginLimiter(clock, new LoginLimiter.Settings(10, 0, Duration.ofMinutes(15), 50_000));

  private boolean fail(String email) {
    if (limiter.tryAcquire(email, IP) instanceof Decision.Allowed allowed) {
      allowed.attempt().failed();
      return true;
    }
    return false;
  }

  private void fillCommonCounter() {
    for (int i = 0; i < 10; i++) {
      assertThat(fail("u" + i + "é@example.test")).as("échec " + (i + 1)).isTrue();
    }
  }

  @ParameterizedTest(name = "variante {index}")
  @ValueSource(
      strings = {
        "vic\uFE70tim@example.test",
        "vic\u06DEtim@example.test",
        "v\u0365ctim@example.test",
        "vic\u0001tim@example.test",
        "vic\ttim@example.test",
        "victim@example.test\u007F",
        "victim@example.test\n",
        "victim@example.test\u00A0",
        "victim@example.test\u3000",
        "víctim@example.test   ",
        "\u212Aate@example.test",
        "autre-é@example.test"
      })
  @DisplayName(
      "SC-GW-026 — toute variante non ASCII tombe dans le compteur commun : refusée après 10 échecs")
  void everyNonAsciiVariantSharesTheCommonCounter(String variant) {
    fillCommonCounter();

    assertThat(limiter.tryAcquire(variant, IP)).isInstanceOf(Decision.Refused.class);
  }

  @Test
  @DisplayName(
      "SC-GW-026 — U+FE70, U+06DE, U+0365, contrôles, répétés et mêlés : 10 tentatives au total")
  void mixedVariantsGetTenAttemptsInTotal() {
    int granted = 0;
    for (String mark : new String[] {"\uFE70", "\u06DE", "\u0365", "\u0001", "\u007F"}) {
      for (int repeat = 1; repeat <= 20; repeat++) {
        granted += fail("vic" + mark.repeat(repeat) + "tim@example.test") ? 1 : 0;
      }
    }

    assertThat(granted).isEqualTo(10);
  }

  @Test
  @DisplayName(
      "SC-GW-026 — balayage : aucun caractère de la BMP hors ASCII imprimable n'ouvre un autre compteur")
  void noBmpCharacterOpensAnotherCounter() {
    fillCommonCounter();
    List<String> escaped = new ArrayList<>();

    for (int c = 0; c <= 0xFFFF; c++) {
      if (c >= 0x20 && c <= 0x7E) {
        continue;
      }
      if (fail("vic" + (char) c + "tim@example.test")) {
        escaped.add("U+%04X".formatted(c));
      }
    }
    for (int c : new int[] {0x1D41A, 0x1F600, 0xE0001, 0x10FFFF}) {
      if (fail("vic" + Character.toString(c) + "tim@example.test")) {
        escaped.add("U+%X".formatted(c));
      }
    }

    assertThat(escaped).as("caractères qui échappent au compteur commun").isEmpty();
  }

  @Test
  @DisplayName(
      "SC-GW-026 — compteur commun plein : un e-mail ASCII garde son compteur et n'est pas bloqué")
  void asciiEmailKeepsItsOwnCounter() {
    fillCommonCounter();
    assertThat(fail("é@example.test")).as("compteur commun plein").isFalse();

    for (int i = 0; i < 10; i++) {
      assertThat(fail(VICTIM)).as("tentative ASCII " + (i + 1)).isTrue();
    }
    assertThat(fail(VICTIM)).isFalse();
    assertThat(fail("VICTIM@Example.TEST  ")).as("casse et espaces normalisés").isFalse();
    assertThat(fail("autre@example.test")).isTrue();
  }

  @Test
  @DisplayName("SC-GW-026 — les échecs ASCII ne remplissent pas le compteur commun")
  void asciiFailuresDoNotFillTheCommonCounter() {
    for (int i = 0; i < 30; i++) {
      assertThat(fail("u" + i + "@example.test")).isTrue();
    }

    fillCommonCounter();
  }

  @Test
  @DisplayName(
      "SC-GW-026 — une connexion réussie avec un e-mail non ASCII ne vide pas le compteur commun")
  void successDoesNotEmptyTheCommonCounter() {
    for (int i = 0; i < 9; i++) {
      assertThat(fail("vic\uFE70tim@example.test")).isTrue();
    }

    ((Decision.Allowed) limiter.tryAcquire("attaquant\uFE70@example.test", IP))
        .attempt()
        .succeeded();

    assertThat(fail("vic\u06DEtim@example.test")).as("dixième échec").isTrue();
    assertThat(fail("v\u0365ctim@example.test")).as("onzième").isFalse();
  }

  @Test
  @DisplayName("SC-GW-007 — le compteur commun suit la même fenêtre de 15 min")
  void commonCounterExpiresWithTheWindow() {
    fillCommonCounter();
    clock.advance(Duration.ofMinutes(15).minusSeconds(1));
    assertThat(fail("é@example.test")).isFalse();

    clock.advance(Duration.ofSeconds(1));
    assertThat(fail("é@example.test")).isTrue();
  }

  @RepeatedTest(20)
  @DisplayName("SC-GW-026 — 50 variantes non ASCII simultanées : 10 places au plus")
  void fiftyConcurrentVariantsGetTenSlots() throws Exception {
    CountDownLatch go = new CountDownLatch(1);
    try (ExecutorService pool = Executors.newFixedThreadPool(50)) {
      List<Future<Boolean>> results = new ArrayList<>();
      for (int i = 0; i < 50; i++) {
        String variant = "vic" + "\uFE70".repeat(i + 1) + "tim@example.test";
        results.add(
            pool.submit(() -> {
              go.await();
              return limiter.tryAcquire(variant, IP) instanceof Decision.Allowed;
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
