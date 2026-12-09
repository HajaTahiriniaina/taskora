package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.exception.TokenRejectedException;
import com.taskora.attachment.domain.model.UserSummaryRow;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Lecture de {@code taskora.user} (colonnes autorisées seulement, jamais {@code password}). */
public interface UserDirectoryPort {

  /**
   * Compte désigné par les revendications d'un jeton vérifié (B-ADR-2) : {@code uid} et {@code
   * username} ensemble (l'e-mail doit correspondre), {@code uid} seul, ou {@code username} seul
   * (jeton de Symfony). Les comparaisons d'e-mail sont faites avec la collation de la colonne.
   *
   * @param uid revendication {@code uid}, ou null
   * @param username revendication {@code username}, ou null
   * @return compte trouvé
   * @throws TokenRejectedException aucune revendication, compte inconnu ou e-mail différent
   */
  UserSummaryRow lookup(@Nullable Integer uid, @Nullable String username);
}
