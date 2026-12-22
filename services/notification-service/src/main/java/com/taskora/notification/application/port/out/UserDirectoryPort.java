package com.taskora.notification.application.port.out;

import com.taskora.notification.domain.model.UserSummary;
import java.util.Optional;

/** Lecture de {@code taskora.user} (colonnes autorisées seulement, jamais {@code password}). */
public interface UserDirectoryPort {

  /**
   * Compte par identifiant.
   *
   * @param id identifiant
   * @return compte, ou vide
   */
  Optional<UserSummary> findById(long id);

  /**
   * Compte par e-mail, comparé en SQL avec la collation de la colonne.
   *
   * @param email e-mail tel que reçu
   * @return compte, ou vide
   */
  Optional<UserSummary> findByEmail(String email);

  /**
   * Compte par identifiant, avec l'égalité de son e-mail et du {@code username} d'un jeton.
   *
   * @param id identifiant
   * @param username revendication {@code username}
   * @return compte et résultat de la comparaison, ou vide
   */
  Optional<MatchedUser> findByIdMatching(long id, String username);

  /**
   * Compte trouvé par identifiant.
   *
   * @param user compte
   * @param emailMatches son e-mail est égal au {@code username} du jeton (collation)
   */
  record MatchedUser(UserSummary user, boolean emailMatches) {}
}
