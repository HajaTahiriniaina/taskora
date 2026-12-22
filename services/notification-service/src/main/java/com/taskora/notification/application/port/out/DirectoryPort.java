package com.taskora.notification.application.port.out;

import java.util.Optional;
import java.util.Set;

/** Lectures croisées de {@code taskora} (N-ADR-2 point 2) ; un id hors INT est absent. */
public interface DirectoryPort {
  Optional<String> boardTitle(long boardId);

  boolean cardExists(long cardId);

  /** Sous-ensemble des ids qui sont des comptes, en une requête. */
  Set<Long> existingUsers(Set<Long> ids);
}
