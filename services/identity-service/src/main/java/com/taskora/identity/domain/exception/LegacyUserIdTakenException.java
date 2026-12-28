package com.taskora.identity.domain.exception;

import com.taskora.identity.domain.model.UserId;

/**
 * L'identifiant du nouveau compte est déjà pris dans taskora.user par un compte créé hors
 * d'identity-service (retour arrière vers Symfony, A9).
 */
public class LegacyUserIdTakenException extends RuntimeException {
  private final int id;

  /**
   * Crée l'exception (503), avec le seul identifiant, qui peut être journalisé.
   *
   * @param id identifiant déjà pris
   */
  public LegacyUserIdTakenException(UserId id) {
    super();
    this.id = id.value();
  }

  /**
   * Identifiant déjà pris dans taskora.user.
   *
   * @return l'identifiant
   */
  public UserId id() {
    return new UserId(id);
  }
}
