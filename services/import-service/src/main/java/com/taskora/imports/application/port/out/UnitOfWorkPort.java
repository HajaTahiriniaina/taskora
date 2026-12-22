package com.taskora.imports.application.port.out;

/** Transaction : appelée seulement depuis {@code application.tx}. */
public interface UnitOfWorkPort {
  /**
   * Exécute le travail dans une transaction.
   *
   * @param work travail
   */
  void inTransaction(TransactionalWork work);
}
