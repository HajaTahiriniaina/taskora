package com.taskora.notification.application.port.in;

import java.util.Map;

/** Compteurs d'invariants de {@code --notification.verify} (N-ADR-11 point 4, lecture seule). */
public interface VerifyNotificationInvariantsUseCase {

  /**
   * Compte les écarts V-N1 à V-N5, dans l'ordre d'affichage.
   *
   * @return compteurs ({@code V-N1.type_inconnu} → n…), nombres seulement
   */
  Map<String, Long> counters();
}
