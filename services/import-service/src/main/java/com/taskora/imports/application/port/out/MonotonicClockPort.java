package com.taskora.imports.application.port.out;

/**
 * Horloge monotone d'une passe de transfert (I-ADR-14 point 1), injectée par le constructeur ; les
 * tests l'avancent.
 */
@FunctionalInterface
public interface MonotonicClockPort {
  /**
   * Instant courant, à la manière de {@link System#nanoTime()}.
   *
   * @return nanosecondes, origine quelconque
   */
  long nanoTime();
}
