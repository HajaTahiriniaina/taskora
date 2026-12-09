package com.taskora.attachment.application.port.out;

/**
 * Transactions. {@code inTransaction} n'est appelé que depuis {@code ..application.tx..}, qui ne
 * dépend d'aucun port ni adaptateur réseau (A-ATT-1 point 4, ArchUnit).
 */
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
