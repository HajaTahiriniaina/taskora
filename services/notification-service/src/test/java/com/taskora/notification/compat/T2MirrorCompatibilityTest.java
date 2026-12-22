package com.taskora.notification.compat;

import com.taskora.notification.compat.T2MirrorSeed.Case;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-NOTIF-024 (critique) — miroir de T2 : Symfony ({@code api:80}) contre notification-service
 * ({@code notification:8080}), même base de la pile jetable {@code taskora-notif-t2-compat}, passes
 * A2 (VAPID vides) et A2-VAPID ({@code -Dcompat.vapid=on}) de docs/ci/requests/notification-t2.md.
 * Rouge avant le code : notification-service répond 404 partout.
 */
@Tag("compat")
class T2MirrorCompatibilityTest {
  static T2MirrorSeed seed;

  @BeforeAll
  static void seedStack() {
    seed = T2MirrorSeed.seed();
  }

  static Stream<Case> compared() {
    return T2MirrorSeed.runnable().stream().filter(Case::compared);
  }

  static Stream<Case> divergent() {
    return T2MirrorSeed.runnable().stream().filter(c -> !c.compared());
  }

  @ParameterizedTest(name = "{index}")
  @MethodSource("compared")
  @DisplayName(
      "SC-NOTIF-024 mêmes statut, Content-Type, Cache-Control, WWW-Authenticate, présence d'Allow,"
          + " arbre JSON et état de push_subscription que Symfony")
  void same(Case c) {
    T2MirrorSeed.assertSame(c, seed.play(c));
  }

  @ParameterizedTest(name = "{index}")
  @MethodSource("divergent")
  @DisplayName(
      "SC-NOTIF-024 divergence nommée (EN5, EN6, EN7, U13, N-DV-1, N-DV-2, N-DV-3, N-DV-6, N-DV-8,"
          + " N-DV-9, N-DV-10) : Symfony décrit, notification-service conforme au contrat")
  void namedDivergence(Case c) throws InterruptedException, ExecutionException {
    seed.assertDivergence(c);
  }
}
