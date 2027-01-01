package com.taskora.identity.application.service;

import com.taskora.identity.application.port.in.AuthResult;
import com.taskora.identity.application.port.in.AuthenticateUseCase;
import com.taskora.identity.application.port.in.LoginCommand;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.TokenIssuerPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.model.User;

/** Connexion. */
public class AuthenticateService implements AuthenticateUseCase {
  private final CredentialVerifier credentials;
  private final TokenIssuerPort tokens;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param users stockage des comptes
   * @param hasher hachage compatible Symfony
   * @param tokens émetteur de jetons
   */
  public AuthenticateService(
      UserRepositoryPort users, PasswordHasherPort hasher, TokenIssuerPort tokens) {
    this.credentials = new CredentialVerifier(users, hasher);
    this.tokens = tokens;
  }

  @Override
  public AuthResult authenticate(LoginCommand command) {
    User user = credentials.verify(command);
    return new AuthResult(tokens.issue(user), UserViews.of(user));
  }
}
