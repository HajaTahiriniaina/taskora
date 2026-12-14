package com.taskora.attachment.application.port.in;

import java.util.Map;

/** Compteurs d'invariants de la commande {@code --attachment.verify} (A-ATT-15, lecture seule). */
public interface VerifyAttachmentInvariantsUseCase {

  /**
   * Compte les écarts, dans l'ordre d'affichage.
   *
   * @return compteurs ({@code V-ATT1.storage_key_hors_motif} → n…), nombres seulement
   */
  Map<String, Long> counters();
}
