package com.taskora.notification.application.port.out;

import java.util.Map;

/**
 * Compteurs d'invariants (N-ADR-11 point 4, V-N1 à V-N5), lecture seule : nombres seulement, jamais
 * un message, un endpoint ni une clé.
 */
public interface InvariantQueryPort {

  /**
   * Compte les écarts, dans l'ordre d'affichage.
   *
   * @return compteurs ({@code V-N1.type_inconnu} → n…)
   */
  Map<String, Long> counters();
}
