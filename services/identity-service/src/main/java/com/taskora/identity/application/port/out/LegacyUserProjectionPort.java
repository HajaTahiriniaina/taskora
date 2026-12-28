package com.taskora.identity.application.port.out;

import com.taskora.identity.domain.model.User;

/** Projection vers taskora.user (A9). */
public interface LegacyUserProjectionPort {
  /**
   * Ajoute un nouveau compte à taskora.user (id explicite), dans la transaction courante (A9) ;
   * n'écrase jamais une ligne existante. Utilisé par l'inscription.
   *
   * @param user compte à projeter
   * @throws com.taskora.identity.domain.exception.LegacyUserIdTakenException si l'id y est déjà
   *     pris
   * @throws com.taskora.identity.domain.exception.EmailAlreadyUsedException si l'e-mail y
   *     appartient déjà à une autre ligne
   */
  void insert(User user);

  /**
   * Écrit le compte dans taskora.user (id explicite, jamais de DELETE), dans la transaction
   * courante (A9) : mise à jour de la ligne de cet id, créée si elle manque. Utilisé par la
   * modification du profil.
   *
   * @param user état à projeter
   * @throws com.taskora.identity.domain.exception.EmailAlreadyUsedException si l'e-mail y
   *     appartient déjà à une autre ligne
   */
  void upsert(User user);
}
