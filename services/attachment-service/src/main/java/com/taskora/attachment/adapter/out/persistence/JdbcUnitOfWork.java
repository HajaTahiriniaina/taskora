package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.TransactionalWork;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Transactions JDBC ({@code TransactionTemplate}), isolation du serveur. */
public final class JdbcUnitOfWork implements UnitOfWorkPort {
  private final TransactionTemplate template;

  /**
   * Crée l'unité de travail.
   *
   * @param transactionManager gestionnaire de transactions de la {@code DataSource}
   */
  public JdbcUnitOfWork(PlatformTransactionManager transactionManager) {
    this.template = new TransactionTemplate(transactionManager);
  }

  @Override
  public <T> T inTransaction(TransactionalWork<T> work) {
    return template.execute(status -> work.run());
  }
}
