package com.taskora.notification.application.port.out;

/**
 * Travail exécuté dans une transaction, sans appel réseau (N-ADR-1 point 4).
 *
 * @param <T> résultat
 */
@FunctionalInterface
public interface TransactionalWork<T> {
  /**
   * Exécute le travail.
   *
   * @return résultat
   */
  T run();
}
