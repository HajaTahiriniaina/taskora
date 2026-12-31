package com.taskora.board.application.port.out;

import java.time.Instant;
import java.util.Optional;

/** Émission du jeton d'inscription (mise-en-production.md, lot 1). */
public interface SignupTokenPort {
  /**
   * Jeton « signup » pour une adresse.
   *
   * @param email e-mail normalisé de la personne invitée
   * @param expiresAt échéance
   * @return le jeton, ou vide sans secret utilisable
   */
  Optional<String> issue(String email, Instant expiresAt);
}
