package com.taskora.imports.application.port.out;

import java.util.Map;

/**
 * Invariants de la file des fichiers (V-I1, V-I3, V-I4, V-I7), lecture seule : nombres seulement,
 * jamais un nom ni une adresse.
 */
public interface VerifyFileInvariantsPort {

  /**
   * Compte les écarts, dans l'ordre d'affichage.
   *
   * @return nombres par invariant
   */
  Map<String, Long> counters();
}
