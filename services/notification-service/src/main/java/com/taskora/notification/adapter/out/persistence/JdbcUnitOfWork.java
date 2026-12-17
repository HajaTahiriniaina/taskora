package com.taskora.notification.adapter.out.persistence;

import com.taskora.notification.application.port.out.TransactionalWork;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactions JDBC en {@code READ COMMITTED} (N-ADR-2 point 2) : pas de verrou d'intervalle sur
 * l'empreinte absente. Un interblocage (1213) ou une ligne modifiée (1020) rejoue la transaction
 * entière, 3 fois au plus (B-ADR-4 point 4).
 */
public final class JdbcUnitOfWork implements UnitOfWorkPort {
  private static final int REPLAYS = 3;

  private final TransactionTemplate template;

  /**
   * Crée l'unité de travail.
   *
   * @param transactionManager gestionnaire de transactions de la {@code DataSource}
   */
  public JdbcUnitOfWork(PlatformTransactionManager transactionManager) {
    this.template = new TransactionTemplate(transactionManager);
    this.template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  @Override
  public <T> T inTransaction(TransactionalWork<T> work) {
    for (int replay = 0; ; replay++) {
      try {
        return template.execute(status -> work.run());
      } catch (RuntimeException e) {
        if (replay >= REPLAYS || !SqlErrors.has(e, SqlErrors.DEADLOCK, SqlErrors.RECORD_CHANGED)) {
          throw e;
        }
      }
    }
  }
}
