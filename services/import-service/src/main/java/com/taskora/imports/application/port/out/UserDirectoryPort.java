package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.model.KnownUser;
import java.util.Optional;

/**
 * Lecture de {@code taskora.user} (colonnes {@code id}, {@code name}, {@code email} seulement) :
 * résolution de l'appelant du JWT (I-ADR-9 point 3) et de {@code --import.owner} (I-ADR-13).
 */
public interface UserDirectoryPort {

  /**
   * Compte par identifiant.
   *
   * @param id identifiant
   * @return compte, ou vide
   */
  Optional<KnownUser> findById(long id);

  /**
   * Compte par e-mail, comparé en SQL avec la collation de la colonne.
   *
   * @param email e-mail tel que reçu
   * @return compte, ou vide
   */
  Optional<KnownUser> findByEmail(String email);

  /**
   * Compte par identifiant, avec l'égalité de son e-mail et du {@code username} d'un jeton, en une
   * seule lecture.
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
  record MatchedUser(KnownUser user, boolean emailMatches) {}
}
