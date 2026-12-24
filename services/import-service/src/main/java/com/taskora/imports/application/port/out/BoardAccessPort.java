package com.taskora.imports.application.port.out;

import java.util.Optional;

/** Droits sur un tableau. */
public interface BoardAccessPort {
  /**
   * Rôle de l'appelant sur un tableau hors corbeille.
   *
   * @param boardId tableau
   * @param userId appelant
   * @return rôle, vide si le tableau n'est pas visible
   */
  Optional<String> role(long boardId, long userId);
}
