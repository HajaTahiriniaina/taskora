package com.taskora.board.adapter.out.persistence;

import com.taskora.board.application.port.out.UnitOfWorkPort;
import com.taskora.board.application.port.out.UnitOfWorkPort.ExtraRetry;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transaction JDBC (B-ADR-1 point 2, isolation du serveur). Un interblocage InnoDB (1213), un délai
 * d'attente de verrou (1205) ou une lecture verrouillante d'une ligne modifiée depuis l'instantané
 * (1020, {@code innodb_snapshot_isolation} actif par défaut depuis MariaDB 11.6) annule la
 * transaction ; le cas d'utilisation entier est rejoué dans une nouvelle transaction, au plus trois
 * fois (quatre exécutions au total), après 10 à 50 ms (B-ADR-4 point 4). Les effets externes ne
 * partent qu'après validation (outbox) : un rejeu n'en duplique aucun.
 */
public class JdbcUnitOfWork implements UnitOfWorkPort {
  /** Rejeux au plus (B-ADR-4 point 4) : une exécution puis jusqu'à trois rejeux. */
  static final int MAX_RETRIES = 3;

  static final int MAX_ATTEMPTS = 1 + MAX_RETRIES;
  static final int MARIADB_DEADLOCK = 1213;
  static final int MARIADB_LOCK_WAIT_TIMEOUT = 1205;
  static final int MARIADB_RECORD_CHANGED = 1020;
  static final int MARIADB_DUPLICATE_ENTRY = 1062;
  static final int MARIADB_FOREIGN_KEY = 1452;
  static final String CARD_NUMBER_INDEX = "uniq_card_board_number";

  /** Contrainte unique {@code (card_id, field_id)} de {@code custom_field_value} (Doctrine). */
  static final String CUSTOM_VALUE_INDEX = "UNIQ_EC7B054ACC9A20443707B0";

  /** Index unique {@code storage_key} de {@code attachment} (Doctrine, B-ADR-16 point 4). */
  static final String ATTACHMENT_KEY_INDEX = "UNIQ_795FD9BB111795A5";

  /**
   * Clé étrangère {@code card_label.label_id} (Doctrine) : étiquette supprimée par Symfony entre la
   * lecture et l'insertion dans {@code card_label}.
   */
  static final String CARD_LABEL_LABEL_FK = "FK_3693A12E33B92F39";

  /**
   * Clé étrangère {@code custom_field_value.field_id} (Doctrine) : champ supprimé par Symfony entre
   * la lecture et l'écriture de la valeur.
   */
  static final String CUSTOM_VALUE_FIELD_FK = "FK_EC7B05443707B0";

  private static final Logger LOG = LoggerFactory.getLogger(JdbcUnitOfWork.class);

  private final TransactionTemplate template;
  private final Runnable onRetriesExhausted;

  /**
   * Crée l'unité de travail.
   *
   * @param transactionManager gestionnaire de la {@code DataSource} unique
   * @param onRetriesExhausted compteur {@code board_tx_retry_exhausted_total}
   */
  public JdbcUnitOfWork(
      PlatformTransactionManager transactionManager, Runnable onRetriesExhausted) {
    this.template = new TransactionTemplate(transactionManager);
    this.onRetriesExhausted = onRetriesExhausted;
  }

  @Override
  public <T> T inTransaction(Supplier<T> work) {
    return inTransaction(Set.of(), work);
  }

  @Override
  public <T> T inTransaction(Set<ExtraRetry> extra, Supplier<T> work) {
    for (int attempt = 1; ; attempt++) {
      try {
        return template.execute(status -> work.get());
      } catch (DataAccessException e) {
        if (!isLockConflict(e) && !isExtraRetry(e, extra)) {
          // Cause SQL journalisée ici (le gestionnaire HTTP n'écrit que la classe, sans message).
          LOG.warn("Transaction annulée (non rejouable) : {}", sqlCause(e));
          throw e;
        }
        if (attempt >= MAX_ATTEMPTS) {
          onRetriesExhausted.run();
          LOG.warn("Transaction abandonnée après {} rejeux : {}", MAX_RETRIES, sqlCause(e));
          throw e;
        }
        LOG.debug(
            "Transaction rejouée après un conflit de verrou (essai {}) : {}", attempt, sqlCause(e));
        pause();
      }
    }
  }

  private static void pause() {
    try {
      Thread.sleep(ThreadLocalRandom.current().nextLong(10, 51));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Cause SQL sans message (qui pourrait citer des valeurs) : {@code SQLState} et code fournisseur.
   *
   * @param failure exception
   * @return description sans donnée
   */
  static String sqlCause(Throwable failure) {
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql) {
        return "sqlState=" + sql.getSQLState() + ", errorCode=" + sql.getErrorCode();
      }
    }
    return failure.getClass().getName();
  }

  /**
   * Interblocage (1213, SQLSTATE 40001), délai d'attente de verrou (1205) ou ligne modifiée depuis
   * l'instantané (1020).
   *
   * @param failure exception
   * @return vrai si la transaction peut être rejouée
   */
  static boolean isLockConflict(Throwable failure) {
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql
          && (sql.getErrorCode() == MARIADB_DEADLOCK
              || sql.getErrorCode() == MARIADB_LOCK_WAIT_TIMEOUT
              || sql.getErrorCode() == MARIADB_RECORD_CHANGED
              || "40001".equals(sql.getSQLState())
              || isCardNumberCollision(sql))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Erreur rejouable déclarée par le cas d'utilisation (B-ADR-15 point 4) : 1062 sur la contrainte
   * unique de {@code custom_field_value} ({@value #CUSTOM_VALUE_INDEX}), 1452 sur les seules clés
   * étrangères {@code card_label.label_id} ({@value #CARD_LABEL_LABEL_FK}) et {@code
   * custom_field_value.field_id} ({@value #CUSTOM_VALUE_FIELD_FK}), cherchées dans le message SQL.
   * Toute autre 1452 (assignés, carte…) est définitive : ni rejeu ni reprise épuisée comptée.
   *
   * @param failure exception
   * @param extra erreurs déclarées
   * @return vrai si la transaction peut être rejouée
   */
  static boolean isExtraRetry(Throwable failure, Set<ExtraRetry> extra) {
    if (extra.isEmpty()) {
      return false;
    }
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof SQLException sql) {
        String message = sql.getMessage();
        if (extra.contains(ExtraRetry.FOREIGN_KEY)
            && sql.getErrorCode() == MARIADB_FOREIGN_KEY
            && message != null
            && (message.contains(CARD_LABEL_LABEL_FK) || message.contains(CUSTOM_VALUE_FIELD_FK))) {
          return true;
        }
        if (extra.contains(ExtraRetry.CUSTOM_VALUE_DUPLICATE)
            && sql.getErrorCode() == MARIADB_DUPLICATE_ENTRY
            && message != null
            && message.contains(CUSTOM_VALUE_INDEX)) {
          return true;
        }
        if (extra.contains(ExtraRetry.ATTACHMENT_STORAGE_KEY_DUPLICATE)
            && sql.getErrorCode() == MARIADB_DUPLICATE_ENTRY
            && message != null
            && message.contains(ATTACHMENT_KEY_INDEX)) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Doublon sur l'index {@code uniq_card_board_number} : numéro de carte pris entre la lecture de
   * {@code MAX(number)} et l'{@code INSERT} (écriture de Symfony hors verrou). Rejouable ; les
   * autres doublons restent des erreurs définitives (409).
   */
  private static boolean isCardNumberCollision(SQLException sql) {
    String message = sql.getMessage();
    return sql.getErrorCode() == MARIADB_DUPLICATE_ENTRY
        && message != null
        && message.contains(CARD_NUMBER_INDEX);
  }
}
