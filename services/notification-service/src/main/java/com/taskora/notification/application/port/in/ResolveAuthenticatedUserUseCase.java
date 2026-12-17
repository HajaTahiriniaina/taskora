package com.taskora.notification.application.port.in;

/** Résolution de l'appelant à partir d'un jeton (B-ADR-2 repris, N-ADR-11 point 1). */
public interface ResolveAuthenticatedUserUseCase {

  /**
   * Vérifie le jeton puis résout le compte ({@code uid}, sinon {@code username}).
   *
   * @param token jeton compact (sans le préfixe {@code Bearer})
   * @return appelant
   * @throws com.taskora.notification.domain.exception.TokenRejectedException jeton refusé ou compte
   *     introuvable
   */
  AuthenticatedUser resolve(String token);
}
