package com.taskora.identity.application.port.in;

import java.time.Instant;

/**
 * Jetons d'une session mobile et profil ; les jetons ne sont jamais affichés.
 *
 * @param token jeton d'accès
 * @param refreshToken jeton de rafraîchissement, connu du seul client
 * @param refreshExpiresAt échéance du jeton de rafraîchissement
 * @param user profil à jour
 */
public record SessionResult(
    String token, String refreshToken, Instant refreshExpiresAt, UserView user) {
  @Override
  public String toString() {
    return "SessionResult[refreshExpiresAt=" + refreshExpiresAt + "]";
  }
}
