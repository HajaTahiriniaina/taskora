package com.taskora.attachment.adapter.out.persistence;

import com.taskora.attachment.application.port.out.TransactionalWork;
import com.taskora.attachment.application.port.out.UnitOfWorkPort;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactions JDBC ({@code TransactionTemplate}), isolation du serveur. Un interblocage (1213),
 * une attente de verrou dépassée (1205) ou une ligne modifiée depuis l'instantané (1020) annule la
 * transaction : le travail entier est rejoué, trois fois au plus. Aucun effet externe n'a lieu dans
 * une transaction.
 */
public final class JdbcUnitOfWork implements UnitOfWorkPort {
  private static final int MAX_ATTEMPTS = 4;
  private static final Set<Integer> LOCK_CONFLICTS = Set.of(1213, 1205, 1020);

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
    for (int attempt = 1; ; attempt++) {
      try {
        return template.execute(status -> work.run());
      } catch (DataAccessException e) {
        if (attempt >= MAX_ATTEMPTS || !isLockConflict(e)) {
          throw e;
        }
        pause();
      }
    }
  }

  private static boolean isLockConflict(Throwable failure) {
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql && LOCK_CONFLICTS.contains(sql.getErrorCode())) {
        return true;
      }
    }
    return false;
  }

  private static void pause() {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextLong(10, 51));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
