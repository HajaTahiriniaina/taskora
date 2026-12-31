package com.taskora.identity.application.port.out;

import com.taskora.identity.domain.model.Email;
import com.taskora.identity.domain.model.HashedPassword;
import java.time.Instant;
import java.util.Optional;

/** Jetons signés des liens d'inscription et de mot de passe (mise-en-production.md, lot 1). */
public interface LinkTokenPort {
  /** Jeton d'inscription authentique, non expiré et émis pour cet e-mail. */
  boolean isValidSignup(String token, Email email, Instant now);

  /** Jeton de mot de passe authentique pour ce hash actuel, non expiré et pour cet e-mail. */
  boolean isValidReset(String token, Email email, HashedPassword currentHash, Instant now);

  /**
   * E-mail annoncé par un jeton de mot de passe, <strong>sans aucune vérification de
   * signature</strong> : sert seulement à trouver le compte dont le hash permet de vérifier le
   * jeton. Ne prouve rien tant que {@link #isValidReset} n'a pas répondu {@code true}.
   */
  Optional<String> claimedResetEmail(String token);

  /**
   * Émet un jeton d'inscription.
   *
   * @throws IllegalStateException si SIGNUP_INVITE_SECRET n'est pas défini
   */
  String issueSignup(Email email, Instant expiresAt);

  /**
   * Émet un jeton de mot de passe, lié au hash actuel.
   *
   * @throws IllegalStateException si SIGNUP_INVITE_SECRET n'est pas défini
   */
  String issueReset(Email email, HashedPassword currentHash, Instant expiresAt);
}
