package com.taskora.board.application.port.out;

import java.util.Collection;
import java.util.Set;

/** Clés de stockage déjà présentes dans {@code attachment} (toutes cartes). */
public interface AttachmentKeysPort {

  /**
   * Clés stockées égales, selon la collation de la colonne, à l'une des clés demandées : une
   * requête {@code IN (…)} à paramètres liés.
   *
   * @param keys clés demandées
   * @return clés telles qu'elles sont stockées
   */
  Set<String> existing(Collection<String> keys);
}
