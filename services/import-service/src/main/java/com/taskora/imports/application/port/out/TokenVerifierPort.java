package com.taskora.imports.application.port.out;

/** Vérification d'un JWT RS256 par la clé publique seule (B-ADR-2), sans tolérance. */
public interface TokenVerifierPort {
  /**
   * Vérifie algorithme, signature et dates.
   *
   * @param token jeton compact
   * @return revendications utiles
   * @throws com.taskora.imports.domain.exception.TokenRejectedException jeton invalide ou expiré
   */
  VerifiedToken verify(String token);
}
