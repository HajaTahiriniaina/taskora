package com.taskora.notification.application.port.out;

/** Vérification d'un JWT RS256 par la clé publique seule (B-ADR-2 repris), sans tolérance. */
public interface TokenVerifierPort {

  /**
   * Vérifie algorithme ({@code RS256} seul), signature, {@code exp} (obligatoire, prioritaire) et
   * {@code iat} (non futur).
   *
   * @param token jeton compact
   * @return revendications utiles
   * @throws com.taskora.notification.domain.exception.TokenRejectedException jeton invalide ou
   *     expiré
   */
  VerifiedToken verify(String token);
}
