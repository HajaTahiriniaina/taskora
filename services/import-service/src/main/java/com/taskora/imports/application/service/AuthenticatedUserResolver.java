package com.taskora.imports.application.service;

/*
 * Copie de AuthenticatedUserResolver de notification-service (N-ADR-11 point 1), I-ADR-9 point 1.
 * Différences : ligne package, imports, et l'identifiant seul est rendu.
 */

import com.taskora.imports.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.imports.application.port.out.TokenVerifierPort;
import com.taskora.imports.application.port.out.UserDirectoryPort;
import com.taskora.imports.application.port.out.UserDirectoryPort.MatchedUser;
import com.taskora.imports.application.port.out.VerifiedToken;
import com.taskora.imports.domain.exception.TokenRejectedException;
import com.taskora.imports.domain.exception.TokenRejection;
import com.taskora.imports.domain.model.KnownUser;
import java.util.function.Supplier;

/**
 * Résolution de l'appelant (B-ADR-2) : jeton vérifié, puis compte désigné par ses revendications
 * ({@code uid} et {@code username} ensemble, {@code uid} seul ou {@code username} seul).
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
  public long resolve(String token) {
    VerifiedToken verified = tokens.verify(token);
    Integer uid = verified.uid();
    String username = verified.username();
    KnownUser user;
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
    return user.id();
  }
}
