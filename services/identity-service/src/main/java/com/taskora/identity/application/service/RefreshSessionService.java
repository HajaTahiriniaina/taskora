package com.taskora.identity.application.service;

import com.taskora.identity.application.port.in.LoginCommand;
import com.taskora.identity.application.port.in.PurgeSessionsUseCase;
import com.taskora.identity.application.port.in.RefreshSessionUseCase;
import com.taskora.identity.application.port.in.SessionResult;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort.SessionRef;
import com.taskora.identity.application.port.out.RefreshTokenPort;
import com.taskora.identity.application.port.out.TokenIssuerPort;
import com.taskora.identity.application.port.out.UnitOfWorkPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.InvalidCredentialsException;
import com.taskora.identity.domain.exception.InvalidRefreshTokenException;
import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.RefreshSession;
import com.taskora.identity.domain.model.RefreshToken;
import com.taskora.identity.domain.model.Renewal;
import com.taskora.identity.domain.model.User;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Sessions longues de l'application mobile (lot 2).
 *
 * <p>Le verrou du compte, pris avant celui de la session, range ouverture, renouvellement et
 * changement de mot de passe l'un après l'autre : aucune session ne survit à un changement.
 */
public class RefreshSessionService implements RefreshSessionUseCase, PurgeSessionsUseCase {
  private final UserRepositoryPort users;
  private final CredentialVerifier credentials;
  private final TokenIssuerPort accessTokens;
  private final RefreshTokenPort tokens;
  private final RefreshSessionRepositoryPort sessions;
  private final UnitOfWorkPort unitOfWork;
  private final Clock clock;

  /**
   * Assemble les cas d'utilisation.
   *
   * @param users stockage des comptes
   * @param hasher contrôle du mot de passe
   * @param accessTokens émetteur de jetons d'accès de courte durée
   * @param tokens tirage et empreinte des jetons de rafraîchissement
   * @param sessions stockage des sessions
   * @param unitOfWork transaction des écritures
   * @param clock horloge
   */
  public RefreshSessionService(
      UserRepositoryPort users,
      PasswordHasherPort hasher,
      TokenIssuerPort accessTokens,
      RefreshTokenPort tokens,
      RefreshSessionRepositoryPort sessions,
      UnitOfWorkPort unitOfWork,
      Clock clock) {
    this.users = users;
    this.credentials = new CredentialVerifier(users, hasher);
    this.accessTokens = accessTokens;
    this.tokens = tokens;
    this.sessions = sessions;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  @Override
  public SessionResult open(LoginCommand command) {
    // bcrypt hors transaction.
    User verified = credentials.verify(command);
    RefreshToken token = tokens.generate();
    return unitOfWork.inTransaction(() -> {
      // Mot de passe changé depuis sa vérification : ses sessions viennent d'être révoquées,
      // celle-ci
      // ne doit pas leur survivre.
      User user =
          users
              .findByIdForUpdate(verified.id())
              .filter(locked -> locked.password().equals(verified.password()))
              .orElseThrow(InvalidCredentialsException::new);
      RefreshSession session =
          RefreshSession.open(
              user.id(), tokens.fingerprint(user.password()), tokens.fingerprint(token), now());
      sessions.insert(session);
      return result(user, token, session);
    });
  }

  @Override
  public SessionResult renew(String refreshToken) {
    Fingerprint presented =
        RefreshToken.parse(refreshToken)
            .map(tokens::fingerprint)
            .orElseThrow(InvalidRefreshTokenException::new);
    SessionRef ref = sessions.findByToken(presented).orElseThrow(InvalidRefreshTokenException::new);
    RefreshToken replacement = tokens.generate();
    Attempt attempt = unitOfWork.inTransaction(() -> renewLocked(ref, presented, replacement));
    // Le refus est levé une fois la transaction validée : la révocation reste enregistrée.
    return attempt
        .result()
        .orElseThrow(() ->
            attempt.reused()
                ? InvalidRefreshTokenException.reused(ref.userId())
                : new InvalidRefreshTokenException());
  }

  private Attempt renewLocked(SessionRef ref, Fingerprint presented, RefreshToken replacement) {
    Optional<User> account = users.findByIdForUpdate(ref.userId());
    Optional<RefreshSession> locked = sessions.lock(ref.sessionId());
    if (account.isEmpty() || locked.isEmpty()) {
      return Attempt.refused(false);
    }
    User user = account.get();
    Instant now = now();
    Renewal renewal =
        locked
            .get()
            .renew(
                presented,
                tokens.fingerprint(replacement),
                tokens.fingerprint(user.password()),
                now);
    return switch (renewal) {
      case Renewal.Refused() -> Attempt.refused(false);
      case Renewal.Revoked(boolean reused) -> {
        sessions.revoke(ref.sessionId(), now);
        yield Attempt.refused(reused);
      }
      case Renewal.Renewed(RefreshSession next) -> {
        sessions.rotate(ref.sessionId(), next);
        yield new Attempt(Optional.of(result(user, replacement, next)), false);
      }
    };
  }

  @Override
  public void close(String refreshToken) {
    RefreshToken.parse(refreshToken)
        .map(tokens::fingerprint)
        .flatMap(sessions::findByToken)
        .ifPresent(ref -> sessions.revoke(ref.sessionId(), now()));
  }

  @Override
  public int purge(int limit) {
    Instant before = now().minus(RefreshSession.RETENTION);
    return unitOfWork.inTransaction(() -> sessions.purgeEndedBefore(before, limit));
  }

  private SessionResult result(User user, RefreshToken token, RefreshSession session) {
    return new SessionResult(
        accessTokens.issue(user), token.value(), session.endsAt(), UserViews.of(user));
  }

  /** À la seconde, comme les dates rendues au client. */
  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.SECONDS);
  }

  /** Ce que la transaction a décidé et enregistré. */
  private record Attempt(Optional<SessionResult> result, boolean reused) {
    static Attempt refused(boolean reused) {
      return new Attempt(Optional.empty(), reused);
    }
  }
}
