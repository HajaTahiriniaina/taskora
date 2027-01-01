package com.taskora.identity.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-MOB-022 à 025 : machine d'état d'une session mobile. */
class RefreshSessionTest {
  private static final Instant LOGIN = Instant.parse("2027-01-01T10:00:00Z");
  private static final Fingerprint PASSWORD = new Fingerprint("mot-de-passe");
  private static final Fingerprint A = new Fingerprint("a");
  private static final Fingerprint B = new Fingerprint("b");
  private static final Fingerprint C = new Fingerprint("c");
  private static final Fingerprint D = new Fingerprint("d");

  private static RefreshSession opened() {
    return RefreshSession.open(new UserId(4), PASSWORD, A, LOGIN);
  }

  private static RefreshSession renewed(
      RefreshSession session, Fingerprint presented, Fingerprint next, Instant now) {
    Renewal renewal = session.renew(presented, next, PASSWORD, now);
    assertThat(renewal).isInstanceOf(Renewal.Renewed.class);
    return ((Renewal.Renewed) renewal).session();
  }

  private static void assertRevoked(Renewal renewal, boolean reused) {
    assertThat(renewal).isEqualTo(new Renewal.Revoked(reused));
  }

  private static Instant day(long days) {
    return LOGIN.plus(Duration.ofDays(days));
  }

  @Test
  @DisplayName("SC-MOB-021 ouverture : un seul jeton, 60 jours")
  void open() {
    RefreshSession s = opened();

    assertThat(s.current()).isEqualTo(A);
    assertThat(s.previous()).isEmpty();
    assertThat(s.startedAt()).isEqualTo(LOGIN);
    assertThat(s.endsAt()).isEqualTo(day(60));
    assertThat(s.revoked()).isFalse();
  }

  @Test
  @DisplayName("SC-MOB-022 renouvellement : le jeton est remplacé, 60 jours de plus")
  void renew() {
    RefreshSession s = renewed(opened(), A, B, day(10));

    assertThat(s.current()).isEqualTo(B);
    assertThat(s.previous()).contains(A);
    assertThat(s.startedAt()).isEqualTo(LOGIN);
    assertThat(s.endsAt()).isEqualTo(day(70));
  }

  @Test
  @DisplayName("SC-MOB-022 jamais plus de 365 jours depuis la connexion")
  void cappedAt365Days() {
    RefreshSession s = opened();
    Fingerprint token = A;
    for (int day = 50; day <= 350; day += 50) {
      Fingerprint next = new Fingerprint("j" + day);
      s = renewed(s, token, next, day(day));
      token = next;
    }

    assertThat(s.endsAt()).isEqualTo(day(365));
    s = renewed(s, token, B, day(365).minusSeconds(1));
    assertThat(s.endsAt()).isEqualTo(day(365));
    assertThat(s.renew(B, C, PASSWORD, day(365))).isEqualTo(new Renewal.Refused());
  }

  @Test
  @DisplayName("SC-MOB-022 60 jours sans utilisation : valable une seconde avant, refusé à l'heure")
  void idleBoundary() {
    renewed(opened(), A, B, day(60).minusSeconds(1));

    assertThat(opened().renew(A, B, PASSWORD, day(60))).isEqualTo(new Renewal.Refused());
  }

  @Test
  @DisplayName("SC-MOB-023 réponse perdue : l'ancien jeton rend un autre remplaçant, à répétition")
  void lostAnswers() {
    RefreshSession s = renewed(opened(), A, B, day(1));
    s = renewed(s, A, C, day(2));

    assertThat(s.current()).isEqualTo(C);
    assertThat(s.previous()).contains(A);

    s = renewed(s, A, D, day(3));
    assertThat(s.current()).isEqualTo(D);
    assertThat(s.previous()).contains(A);
    assertThat(s.endsAt()).isEqualTo(day(63));
  }

  @Test
  @DisplayName("SC-MOB-024 remplaçant annulé présenté : toute la session est révoquée")
  void cancelledReplacement() {
    RefreshSession s = renewed(renewed(opened(), A, B, day(1)), A, C, day(2));

    assertRevoked(s.renew(B, D, PASSWORD, day(3)), true);
  }

  @Test
  @DisplayName("SC-MOB-024 jeton dont le remplaçant a servi : toute la session est révoquée")
  void replacedTokenAfterUse() {
    RefreshSession s = renewed(renewed(opened(), A, B, day(1)), B, C, day(2));

    assertRevoked(s.renew(A, D, PASSWORD, day(3)), true);
  }

  @Test
  @DisplayName("SC-MOB-025 mot de passe différent de celui de la connexion : session révoquée")
  void otherPassword() {
    assertRevoked(opened().renew(A, B, new Fingerprint("autre"), day(1)), false);
  }

  @Test
  @DisplayName("SC-MOB-024, 026 session révoquée : refus, sans nouvelle écriture")
  void alreadyRevoked() {
    RefreshSession s =
        new RefreshSession(
            new UserId(4), PASSWORD, A, java.util.Optional.empty(), LOGIN, day(60), true);

    assertThat(s.renew(A, B, PASSWORD, day(1))).isEqualTo(new Renewal.Refused());
    assertThat(s.renew(C, B, PASSWORD, day(1))).isEqualTo(new Renewal.Refused());
  }
}
