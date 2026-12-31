package com.taskora.identity.application.port.in;

/** Jetons des liens demandés sur le serveur. */
public interface CreateAccountLinkUseCase {
  /**
   * Jeton d'inscription de 7 jours pour une adresse sans compte.
   *
   * @throws com.taskora.identity.domain.exception.ValidationException adresse invalide
   * @throws com.taskora.identity.domain.exception.EmailAlreadyUsedException compte existant
   */
  String signupToken(String rawEmail);

  /**
   * Jeton de mot de passe d'une heure pour un compte existant.
   *
   * @throws com.taskora.identity.domain.exception.ValidationException adresse invalide
   * @throws com.taskora.identity.domain.exception.UnknownAccountException aucun compte
   */
  String resetToken(String rawEmail);
}
