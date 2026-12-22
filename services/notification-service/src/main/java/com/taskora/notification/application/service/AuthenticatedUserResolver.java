package com.taskora.notification.application.service;

/*
 * Copie de AuthenticatedUserResolver d'attachment-service
 * (services/attachment-service/src/main/java/com/taskora/attachment/application/service/, commit
 * 4f34fa2), N-ADR-11 point 1. Différences : ligne package, imports, UserSummary.
 */

import com.taskora.notification.application.port.in.AuthenticatedUser;
import com.taskora.notification.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.notification.application.port.out.TokenVerifierPort;
import com.taskora.notification.application.port.out.UserDirectoryPort;
import com.taskora.notification.application.port.out.UserDirectoryPort.MatchedUser;
import com.taskora.notification.application.port.out.VerifiedToken;
import com.taskora.notification.domain.exception.TokenRejectedException;
import com.taskora.notification.domain.exception.TokenRejection;
import com.taskora.notification.domain.model.UserSummary;
import java.util.function.Supplier;

/**
 * Résolution de l'appelant (B-ADR-2 repris) : jeton vérifié, puis compte désigné par ses
 * revendications ({@code uid} et {@code username} ensemble, {@code uid} seul ou {@code username}
 * seul) ; la décision (compte inconnu, e-mail différent, aucune revendication) est prise ici ;
 * l'annuaire ne fait que lire.
 */
public final class AuthenticatedUserResolver implements ResolveAuthenticatedUserUseCase {
  private static final Supplier<TokenRejectedException> UNKNOWN_ACCOUNT =
      () -> new TokenRejectedException(TokenRejection.UNKNOWN_ACCOUNT);

  private final TokenVerifierPort tokens;
  private final UserDirectoryPort users;

  /**
   * Crée le cas d'utilisation.
   *
   * @param tokens vérification des jetons
   * @param users lecture de {@code taskora.user}
   */
  public AuthenticatedUserResolver(TokenVerifierPort tokens, UserDirectoryPort users) {
    this.tokens = tokens;
    this.users = users;
  }

  @Override
  public AuthenticatedUser resolve(String token) {
    VerifiedToken verified = tokens.verify(token);
    Integer uid = verified.uid();
    String username = verified.username();
    UserSummary user;
    if (uid != null && username != null) {
      MatchedUser matched = users.findByIdMatching(uid, username).orElseThrow(UNKNOWN_ACCOUNT);
      if (!matched.emailMatches()) {
        throw new TokenRejectedException(TokenRejection.INVALID);
      }
      user = matched.user();
    } else if (uid != null) {
      user = users.findById(uid).orElseThrow(UNKNOWN_ACCOUNT);
    } else if (username != null) {
      user = users.findByEmail(username).orElseThrow(UNKNOWN_ACCOUNT);
    } else {
      throw new TokenRejectedException(TokenRejection.NO_USERNAME);
    }
    return new AuthenticatedUser(user.id(), user.email());
  }
}
