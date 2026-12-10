package com.taskora.attachment.application.port.out;

import com.taskora.attachment.domain.model.UserSummaryRow;
import java.util.Optional;

/** Lecture de {@code taskora.user} (colonnes autorisées seulement, jamais {@code password}). */
public interface UserDirectoryPort {

  /**
   * Compte par identifiant.
   *
   * @param id identifiant
   * @return compte, ou vide
   */
  Optional<UserSummaryRow> findById(long id);

  /**
   * Compte par e-mail, comparé en SQL avec la collation de la colonne.
   *
   * @param email e-mail tel que reçu
   * @return compte, ou vide
   */
  Optional<UserSummaryRow> findByEmail(String email);

  /**
   * Compte par identifiant, avec l'égalité de son e-mail et du {@code username} d'un jeton, en une
   * seule lecture (collation de la colonne conservée).
   *
   * @param id identifiant
   * @param username revendication {@code username} du jeton
   * @return compte et résultat de la comparaison, ou vide
   */
  Optional<MatchedUser> findByIdMatching(long id, String username);

  /**
   * Compte trouvé par identifiant.
   *
   * @param user compte
   * @param emailMatches son e-mail est égal au {@code username} du jeton (collation)
   */
  record MatchedUser(UserSummaryRow user, boolean emailMatches) {}
}
