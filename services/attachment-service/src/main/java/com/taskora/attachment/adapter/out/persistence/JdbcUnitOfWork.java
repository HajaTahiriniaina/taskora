package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.TransactionalWork;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import org.springframework.transaction.PlatformTransactionManager;

/** Transactions JDBC ({@code TransactionTemplate}), isolation du serveur. */
public final class JdbcUnitOfWork implements UnitOfWorkPort {
  private final PlatformTransactionManager transactionManager;

  /**
   * Crée l'unité de travail.
   *
   * @param transactionManager gestionnaire de transactions de la {@code DataSource}
   */
  public JdbcUnitOfWork(PlatformTransactionManager transactionManager) {
    this.transactionManager = transactionManager;
  }

  @Override
  public <T> T inTransaction(TransactionalWork<T> work) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
