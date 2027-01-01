package com.taskora.identity.application.service;

import com.taskora.identity.application.port.in.ResetPasswordCommand;
import com.taskora.identity.application.port.in.ResetPasswordUseCase;
import com.taskora.identity.application.port.out.LegacyUserProjectionPort;
import com.taskora.identity.application.port.out.LinkTokenPort;
import com.taskora.identity.application.port.out.PasswordHasherPort;
import com.taskora.identity.application.port.out.RefreshSessionRepositoryPort;
import com.taskora.identity.application.port.out.UnitOfWorkPort;
import com.taskora.identity.application.port.out.UserRepositoryPort;
import com.taskora.identity.domain.exception.LinkRejectedException;
import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.PlainPassword;
import com.taskora.identity.domain.model.User;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** Nouveau mot de passe par lien (P-ADR-2) : tous les refus de jeton sont identiques. */
public class PasswordResetService implements ResetPasswordUseCase {
  /** Sert à vérifier une signature même sans compte : mêmes calculs, résultat jamais retenu. */
  private static final HashedPassword UNKNOWN_ACCOUNT_HASH =
      new HashedPassword("$2y$13$aucun.compte.pour.cette.adresse");

  private final UserRepositoryPort users;
  private final PasswordHasherPort hasher;
  private final LegacyUserProjectionPort projection;
  private final LinkTokenPort links;
  private final RefreshSessionRepositoryPort sessions;
  private final UnitOfWorkPort unitOfWork;
  private final Clock clock;

  /**
   * Assemble le cas d'utilisation.
   *
   * @param users stockage des comptes
   * @param hasher hachage compatible Symfony
   * @param projection projection taskora.user
   * @param links contrôle du jeton
   * @param sessions sessions mobiles, révoquées avec le mot de passe
   * @param unitOfWork transaction de l'écriture
   * @param clock horloge
   */
  public PasswordResetService(
      UserRepositoryPort users,
      PasswordHasherPort hasher,
      LegacyUserProjectionPort projection,
      LinkTokenPort links,
      RefreshSessionRepositoryPort sessions,
      UnitOfWorkPort unitOfWork,
      Clock clock) {
    this.users = users;
    this.hasher = hasher;
    this.projection = projection;
    this.links = links;
    this.sessions = sessions;
    this.unitOfWork = unitOfWork;
    this.clock = clock;
  }

  @Override
  public void reset(ResetPasswordCommand command) {
    PlainPassword password = PlainPassword.of(command.password());
    password.requireMinimumLength();
    password.requireMaximumLength();
    String token = command.token();
    if (token == null) {
      throw new LinkRejectedException();
    }
    Email email =
        links.claimedResetEmail(token).map(Email::ofStored).orElseThrow(LinkRejectedException::new);
    Optional<User> found = users.findByEmail(email);
    HashedPassword current = found.map(User::password).orElse(UNKNOWN_ACCOUNT_HASH);
    boolean valid = links.isValidReset(token, email, current, clock.instant());
    if (!valid || found.isEmpty()) {
      throw new LinkRejectedException();
    }
    User user = found.get();
    // bcrypt hors transaction, et seulement pour un jeton valable.
    HashedPassword next = hasher.hash(password);
    unitOfWork.inTransaction(() -> {
      if (!users.replacePassword(user.id(), current, next)) {
        throw new LinkRejectedException();
      }
      // Avant la relecture sans verrou : après elle, InnoDB refuserait (erreur 1020) d'écrire une
      // session renouvelée entre-temps.
      sessions.revokeAll(user.id(), clock.instant().truncatedTo(ChronoUnit.SECONDS));
      // Relecture : nom ou couleur ont pu changer depuis la première lecture.
      User updated = users.findById(user.id()).orElse(user).withPassword(next);
      projection.upsert(updated);
      return updated;
    });
  }
}
