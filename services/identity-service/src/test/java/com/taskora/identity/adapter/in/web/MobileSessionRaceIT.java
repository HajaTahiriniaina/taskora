package com.taskora.identity.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.identity.support.AccountLock;
import com.taskora.identity.support.MobileSessionTestBase;
import com.taskora.identity.support.MobileSessions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** SC-MOB-024 et 025 : demandes réellement simultanées, sur la vraie base. */
class MobileSessionRaceIT extends MobileSessionTestBase {

  private static List<MvcResult> together(List<Callable<MvcResult>> requests) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(requests.size());
    CountDownLatch start = new CountDownLatch(1);
    try {
      List<Future<MvcResult>> pending = new ArrayList<>();
      for (Callable<MvcResult> request : requests) {
        pending.add(
            pool.submit(() -> {
              start.await();
              return request.call();
            }));
      }
      start.countDown();
      List<MvcResult> results = new ArrayList<>();
      for (Future<MvcResult> request : pending) {
        results.add(request.get(60, TimeUnit.SECONDS));
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }

  private static int status(MvcResult r) {
    return r.getResponse().getStatus();
  }

  @RepeatedTest(15)
  @DisplayName(
      "SC-MOB-024 huit renouvellements simultanés : un seul des jetons rendus reste valable")
  void sameTokenEightTimes() throws Exception {
    String token = openSession();

    List<String> issued =
        together(Collections.nCopies(8, () -> refresh(token))).stream()
            .map(MobileSessionTestBase::refreshToken)
            .toList();

    assertThat(issued).doesNotHaveDuplicates();
    String current =
        (String)
            query("SELECT current_token FROM identity.refresh_session")
                .getFirst()
                .get("current_token");
    assertThat(issued.stream().filter(t -> MobileSessions.sha256(t).equals(current))).hasSize(1);
    String valid =
        issued.stream().filter(t -> MobileSessions.sha256(t).equals(current)).findFirst().get();
    String cancelled = issued.stream().filter(t -> !t.equals(valid)).findFirst().get();
    assertRefused(refresh(cancelled));
    assertRefused(refresh(valid));
    assertRefused(refresh(token));
  }

  @RepeatedTest(15)
  @DisplayName("SC-MOB-024 jeton copié et jeton courant ensemble : la session finit révoquée")
  void reuseDuringRenewal() throws Exception {
    final String other = openSession();
    String first = openSession();
    String second = refreshToken(refresh(first));
    String third = refreshToken(refresh(second));

    List<MvcResult> results = together(List.of(() -> refresh(first), () -> refresh(third)));

    assertRefused(results.getFirst());
    if (status(results.getLast()) == 200) {
      assertRefused(refresh(refreshToken(results.getLast())));
    }
    assertRefused(refresh(third));
    assertThat(status(refresh(other))).isEqualTo(200);
  }

  @RepeatedTest(10)
  @DisplayName("SC-MOB-025 mot de passe changé pendant renouvellements et connexions : tout tombe")
  void passwordChangeDuringEverything() throws Exception {
    List<String> tokens = List.of(openSession(), openSession(), openSession());
    String link = resetLink();
    List<Callable<MvcResult>> requests = new ArrayList<>();
    requests.add(() -> patchMe(webToken, CHANGE_PASSWORD));
    requests.add(() -> resetWith(link, NEW_PASSWORD));
    for (String token : tokens) {
      requests.add(() -> refresh(token));
    }
    requests.add(() -> logout(tokens.getFirst()));
    requests.add(() -> mobileLogin(PASSWORD));
    requests.add(() -> mobileLogin(PASSWORD));

    List<MvcResult> results = together(requests);

    // Un seul des deux changements l'emporte ; l'autre est refusé proprement.
    assertThat(List.of(status(results.getFirst()), status(results.get(1))))
        .isIn(List.of(200, 400), List.of(400, 204));
    assertThat(results.subList(2, results.size()))
        .allMatch(r -> Set.of(200, 204, 401).contains(status(r)));
    assertThat(liveSessions()).isZero();
    List<String> all = new ArrayList<>(tokens);
    results.stream()
        .filter(r -> status(r) == 200 && json(r).has("refreshToken"))
        .forEach(r -> all.add(refreshToken(r)));
    for (String token : all) {
      assertRefused(refresh(token));
    }
    assertThat(status(mobileLogin(NEW_PASSWORD))).isEqualTo(200);
  }

  @Test
  @DisplayName("SC-MOB-025 mot de passe changé, puis renouvellement qui attendait : refus")
  void changeThenRenewal() throws Exception {
    String token = openSession();

    List<MvcResult> r =
        AccountLock.inOrder(EMAIL, () -> patchMe(webToken, CHANGE_PASSWORD), () -> refresh(token));

    assertThat(status(r.getFirst())).isEqualTo(200);
    assertRefused(r.get(1));
  }

  @Test
  @DisplayName("SC-MOB-025 renouvellement, puis lien qui attendait : le nouveau jeton est refusé")
  void renewalThenReset() throws Exception {
    String token = openSession();
    String link = resetLink();

    List<MvcResult> r =
        AccountLock.inOrder(EMAIL, () -> refresh(token), () -> resetWith(link, NEW_PASSWORD));

    assertThat(status(r.get(1))).isEqualTo(204);
    assertRefused(refresh(refreshToken(r.getFirst())));
  }

  @Test
  @DisplayName("SC-MOB-025 connexion vérifiée avec l'ancien mot de passe, lien passé avant : refus")
  void resetThenLogin() throws Exception {
    String link = resetLink();

    List<MvcResult> r =
        AccountLock.inOrder(
            EMAIL, () -> resetWith(link, NEW_PASSWORD), () -> mobileLogin(PASSWORD));

    assertThat(status(r.getFirst())).isEqualTo(204);
    assertAuthError(r.get(1), "Invalid credentials.");
    assertThat(sessions()).isZero();
  }
}
