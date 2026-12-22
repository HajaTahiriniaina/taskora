package com.taskora.security.jwt;

import java.time.Instant;

/** Résultat de la validation d'un jeton : accepté ou refusé avec son motif Lexik. */
public sealed interface JwtValidation {

  /**
   * Jeton accepté.
   *
   * @param username claim {@code username} (chaîne vide s'il est absent : le service le refuse
   *     lui-même)
   * @param expiresAt instant d'expiration
   */
  record Valid(String username, Instant expiresAt) implements JwtValidation {}

  /**
   * Jeton refusé.
   *
   * @param error motif Lexik
   */
  record Rejected(LexikError error) implements JwtValidation {}
}
