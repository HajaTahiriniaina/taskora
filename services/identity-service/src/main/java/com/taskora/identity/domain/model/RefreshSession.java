package com.taskora.identity.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Session longue de l'application mobile (lot 2) : un seul jeton valable, et le précédent tant que
 * son remplaçant n'a jamais servi (réponse perdue).
 *
 * @param userId compte
 * @param password empreinte du hachage du mot de passe à la connexion
 * @param current empreinte du jeton valable
 * @param previous empreinte du jeton qu'il remplace ; vide avant le premier renouvellement
 * @param startedAt connexion
 * @param endsAt échéance, ou révocation si elle est plus tôt
 * @param revoked session révoquée
 */
public record RefreshSession(
    UserId userId,
    Fingerprint password,
    Fingerprint current,
    Optional<Fingerprint> previous,
    Instant startedAt,
    Instant endsAt,
    boolean revoked) {
  /** Durée sans utilisation. */
  public static final Duration IDLE = Duration.ofDays(60);

  /** Durée totale depuis la connexion. */
  public static final Duration MAXIMUM = Duration.ofDays(365);

  /** Conservation d'une session finie. */
  public static final Duration RETENTION = Duration.ofDays(30);

  /**
   * Ouvre une session.
   *
   * @param userId compte authentifié
   * @param password empreinte du hachage de son mot de passe
   * @param token empreinte du premier jeton
   * @param now instant de la connexion
   * @return session ouverte
   */
  public static RefreshSession open(
      UserId userId, Fingerprint password, Fingerprint token, Instant now) {
    return new RefreshSession(
        userId, password, token, Optional.empty(), now, now.plus(IDLE), false);
  }

  /**
   * Décide d'un renouvellement ; this reste inchangé.
   *
   * <p>Le jeton présenté doit avoir été émis par cette session : s'il n'est ni le jeton valable ni
   * celui qu'il remplace, il a déjà été remplacé ou annulé, ce qui trahit une copie.
   *
   * @param presented empreinte du jeton présenté
   * @param replacement empreinte du jeton à émettre
   * @param accountPassword empreinte du hachage actuel du mot de passe du compte
   * @param now instant de la demande, lu une fois les verrous obtenus
   * @return issue
   */
  public Renewal renew(
      Fingerprint presented, Fingerprint replacement, Fingerprint accountPassword, Instant now) {
    if (revoked || !now.isBefore(endsAt)) {
      return new Renewal.Refused();
    }
    if (!password.equals(accountPassword)) {
      return new Renewal.Revoked(false);
    }
    if (!presented.equals(current) && !previous.equals(Optional.of(presented))) {
      return new Renewal.Revoked(true);
    }
    Instant idleEnd = now.plus(IDLE);
    Instant lastEnd = startedAt.plus(MAXIMUM);
    return new Renewal.Renewed(
        new RefreshSession(
            userId,
            password,
            replacement,
            Optional.of(presented),
            startedAt,
            idleEnd.isBefore(lastEnd) ? idleEnd : lastEnd,
            false));
  }
}
