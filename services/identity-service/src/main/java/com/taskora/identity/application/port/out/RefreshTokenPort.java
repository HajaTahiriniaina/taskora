package com.taskora.identity.application.port.out;

import com.taskora.identity.domain.model.Fingerprint;
import com.taskora.identity.domain.model.HashedPassword;
import com.taskora.identity.domain.model.RefreshToken;

/** Tirage et empreinte des jetons de rafraîchissement. */
public interface RefreshTokenPort {
  /**
   * Tire un jeton de 256 bits d'un générateur cryptographique.
   *
   * @return jeton
   */
  RefreshToken generate();

  /**
   * Empreinte enregistrée et cherchée à la place du jeton.
   *
   * @param token jeton
   * @return SHA-256
   */
  Fingerprint fingerprint(RefreshToken token);

  /**
   * Empreinte du hachage d'un mot de passe : elle change avec lui.
   *
   * @param password hachage enregistré
   * @return SHA-256
   */
  Fingerprint fingerprint(HashedPassword password);
}
