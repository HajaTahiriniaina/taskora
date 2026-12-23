package com.taskora.imports.application.port.in;

import java.util.Map;

/** Compteurs d'invariants de {@code --import.verify} (I-ADR-13 point 2, lecture seule). */
public interface VerifyImportInvariantsUseCase {

  /**
   * Compte les écarts, dans l'ordre d'affichage.
   *
   * @return nombres par invariant ({@code V-I1.…}, {@code V-I3.…}, {@code V-I4.…}, {@code V-I7.…})
   */
  Map<String, Long> counters();
}
