package com.taskora.attachment.application.port.out;

/**
 * Travail exécuté dans une transaction ({@link UnitOfWorkPort}), sans appel réseau (A-ATT-1 point
 * 4).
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
