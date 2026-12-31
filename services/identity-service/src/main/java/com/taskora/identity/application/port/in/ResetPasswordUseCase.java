package com.taskora.identity.application.port.in;

/** Nouveau mot de passe avec un lien. */
public interface ResetPasswordUseCase {
  /**
   * Remplace le mot de passe ; aucune connexion automatique.
   *
   * @throws com.taskora.identity.domain.exception.ValidationException mot de passe trop court
   * @throws com.taskora.identity.domain.exception.PasswordTooLongException plus de 4096 octets
   * @throws com.taskora.identity.domain.exception.LinkRejectedException jeton refusé
   */
  void reset(ResetPasswordCommand command);
}
