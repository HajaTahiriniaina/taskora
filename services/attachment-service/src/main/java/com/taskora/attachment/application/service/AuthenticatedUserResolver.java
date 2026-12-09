package com.taskora.attachment.application.service;

import com.taskora.attachment.application.port.in.AuthenticatedUser;
import com.taskora.attachment.application.port.in.ResolveAuthenticatedUserUseCase;
import com.taskora.attachment.application.port.out.TokenVerifierPort;
import com.taskora.attachment.application.port.out.UserDirectoryPort;
import com.taskora.attachment.application.port.out.VerifiedToken;
import com.taskora.attachment.domain.model.UserSummaryRow;

/**
 * Résolution de l'appelant (B-ADR-2 repris) : jeton vérifié, puis compte désigné par ses
 * revendications ({@code uid} et {@code username} ensemble, {@code uid} seul ou {@code username}
 * seul) ; la règle de correspondance vit avec la requête SQL, dans l'annuaire.
 */
public final class AuthenticatedUserResolver implements ResolveAuthenticatedUserUseCase {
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
    UserSummaryRow user = users.lookup(verified.uid(), verified.username());
    return new AuthenticatedUser(user.id(), user.email());
  }
}
