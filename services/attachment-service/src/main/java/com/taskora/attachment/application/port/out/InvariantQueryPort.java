package com.taskora.attachment.application.port.out;

import java.util.Map;

/**
 * Compteurs d'invariants (A-ATT-15, V-ATT1 à V-ATT5), lecture seule : nombres seulement, jamais une
 * clé, un nom ou une adresse.
 */
public interface InvariantQueryPort {

  /**
   * Compte les écarts, dans l'ordre d'affichage.
   *
   * @return compteurs ({@code V-ATT1.storage_key_hors_motif} → n…)
   */
  Map<String, Long> counters();
}
