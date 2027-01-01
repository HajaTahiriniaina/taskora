package com.taskora.identity.application.port.in;

/** Sessions longues de l'application mobile (lot 2). */
public interface RefreshSessionUseCase {
  /**
   * Connexion avec ouverture d'une session.
   *
   * @param command identifiants
   * @return jetons et profil
   * @throws com.taskora.identity.domain.exception.InvalidCredentialsException mêmes refus que la
   *     connexion du web
   */
  SessionResult open(LoginCommand command);

  /**
   * Remplace un jeton de rafraîchissement.
   *
   * @param refreshToken jeton présenté, tel que reçu
   * @return nouveaux jetons et profil à jour
   * @throws com.taskora.identity.domain.exception.InvalidRefreshTokenException tout refus
   */
  SessionResult renew(String refreshToken);

  /**
   * Révoque la session d'un jeton ; sans effet si le jeton est mal formé ou inconnu.
   *
   * @param refreshToken jeton présenté, tel que reçu
   */
  void close(String refreshToken);
}
