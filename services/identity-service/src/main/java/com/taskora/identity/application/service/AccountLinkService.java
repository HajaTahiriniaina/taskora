package com.taskora.identity.application.service;

import com.taskora.identity.application.port.in.CreateAccountLinkUseCase;
import com.taskora.identity.application.port.out.LinkTokenPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.EmailAlreadyUsedException;
import com.taskora.identity.domain.exception.UnknownAccountException;
import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.User;
import java.time.Clock;
import java.time.Duration;

/** Liens d'inscription et de mot de passe demandés sur le serveur. */
public class AccountLinkService implements CreateAccountLinkUseCase {
  static final Duration SIGNUP_LIFETIME = Duration.ofDays(7);
  static final Duration RESET_LIFETIME = Duration.ofHours(1);

  private final UserRepositoryPort users;
  private final LinkTokenPort links;
  private final Clock clock;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param users stockage des comptes
   * @param links émission des jetons
   * @param clock horloge des échéances
   */
  public AccountLinkService(UserRepositoryPort users, LinkTokenPort links, Clock clock) {
    this.users = users;
    this.links = links;
    this.clock = clock;
  }

  @Override
  public String signupToken(String rawEmail) {
    Email email = Email.fromRegistration(rawEmail);
    if (users.existsByEmail(email)) {
      throw new EmailAlreadyUsedException();
    }
    return links.issueSignup(email, clock.instant().plus(SIGNUP_LIFETIME));
  }

  @Override
  public String resetToken(String rawEmail) {
    Email email = Email.fromRegistration(rawEmail);
    User user = users.findByEmail(email).orElseThrow(UnknownAccountException::new);
    return links.issueReset(email, user.password(), clock.instant().plus(RESET_LIFETIME));
  }
}
