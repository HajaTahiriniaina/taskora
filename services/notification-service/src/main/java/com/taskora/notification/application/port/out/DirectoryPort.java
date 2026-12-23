package com.taskora.notification.application.port.out;

import java.util.Optional;
import java.util.Set;

/** Lectures croisées de {@code taskora} (N-ADR-2 point 2) ; un id hors INT est absent. */
public interface DirectoryPort {
  /**
   * Titre d'un tableau.
   *
   * @param boardId identifiant
   * @return titre, vide si le tableau n'existe pas
   */
  Optional<String> boardTitle(long boardId);

  /**
   * Présence d'une carte.
   *
   * @param cardId identifiant
   * @return vrai si la carte existe
   */
  boolean cardExists(long cardId);

  /** Sous-ensemble des ids qui sont des comptes, en une requête. */
  Set<Long> existingUsers(Set<Long> ids);
}
