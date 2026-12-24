package com.taskora.imports.application.port.in;

/** Résolution de l'appelant d'un jeton porteur (I-ADR-9). */
public interface ResolveAuthenticatedUserUseCase {
  /**
   * Vérifie le jeton et relit le compte.
   *
   * @param token jeton compact
   * @return identifiant du compte
   * @throws com.taskora.imports.domain.exception.TokenRejectedException jeton ou compte refusé
   */
  long resolve(String token);
}
