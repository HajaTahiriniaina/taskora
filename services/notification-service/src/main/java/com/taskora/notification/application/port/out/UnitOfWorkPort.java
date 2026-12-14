package com.taskora.notification.application.port.out;

/** Transactions, appelées seulement depuis {@code ..application.tx..} (N-ADR-1 point 4). */
public interface UnitOfWorkPort {
  /**
   * Exécute un travail dans une transaction.
   *
   * @param work travail
   * @param <T> résultat
   * @return résultat
   */
  <T> T inTransaction(TransactionalWork<T> work);
}
