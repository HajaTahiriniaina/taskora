package com.taskora.imports.adapter.out.persistence;

import com.taskora.imports.application.port.out.TransactionalWork;
import com.taskora.imports.application.port.out.UnitOfWorkPort;
import org.springframework.transaction.support.TransactionOperations;

/** Transaction Spring sur la source de données du compte {@code import}. */
public class JdbcUnitOfWork implements UnitOfWorkPort {
  private final TransactionOperations transactions;

  /**
   * Crée l'unité de travail.
   *
   * @param transactions transactions
   */
  public JdbcUnitOfWork(TransactionOperations transactions) {
    this.transactions = transactions;
  }

  @Override
  public void inTransaction(TransactionalWork work) {
    transactions.executeWithoutResult(status -> work.run());
  }
}
