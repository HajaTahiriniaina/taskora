package com.taskora.notification.compat;

import com.taskora.notification.compat.T1MirrorSeed.Case;
import io.restassured.response.Response;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * SC-NOTIF-021 (critique) — miroir de T1 : Symfony ({@code api:80}) contre notification-service
 * ({@code notification:8080}), même base, mêmes requêtes sur des données identiques (corpus semé
 * par l'API Symfony puis par JDBC root), règles de comparaison de {@code x-tranches.T1.mirror}.
 * Exécuté par Manuel et la CI sur la pile jetable {@code taskora-notif-t1-compat} (tag {@code
 * compat}). Rouge avant le code : notification-service répond 404 partout.
 *
 * <p>Propriétés : {@code compat.symfony.url}, {@code compat.notification.url}, {@code
 * compat.db.url}, {@code compat.db.user} ; variable d'environnement {@code COMPAT_DB_ROOT_PASSWORD}
 * (jamais journalisée).
 */
@Tag("compat")
class T1MirrorCompatibilityTest {
  static T1MirrorSeed seed;

  @BeforeAll
  static void seedStack() {
    seed = T1MirrorSeed.seed();
  }

  static Stream<Case> compared() {
    return T1MirrorSeed.corpus().stream().filter(Case::compared);
  }

  static Stream<Case> divergent() {
    return T1MirrorSeed.corpus().stream().filter(c -> !c.compared());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("compared")
  @DisplayName(
      "SC-NOTIF-021 mêmes statut, Content-Type, Cache-Control, WWW-Authenticate, présence d'Allow et"
          + " arbre JSON que Symfony")
  void same(Case c) {
    Response[] r = seed.play(c);
    T1MirrorSeed.assertSame(c.label(), r[0], r[1]);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("divergent")
  @DisplayName(
      "SC-NOTIF-021 divergence nommée (EN1, EN2, EN3, EN4, N-DV-8, N-DV-10) : Symfony de main ou corrigé"
          + " (PR #54), notification-service conforme au contrat")
  void namedDivergence(Case c) {
    Response[] r = seed.play(c);
    seed.assertDivergence(c, r[0], r[1]);
  }
}
