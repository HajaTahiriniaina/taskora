package com.taskora.attachment.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Issue inconnue d'un {@code COMMIT} (B1) : le premier {@code commit} d'une connexion qui a inséré
 * un reçu est réellement exécuté (ou annulé) sur MariaDB, puis une exception de coupure est levée.
 * Option : les requêtes suivantes sur les reçus échouent (relecture impossible).
 *
 * <p>{@link #armPending} : la connexion est perdue pour le client alors que le {@code COMMIT} est
 * encore en cours côté serveur ; la transaction reste ouverte, avec ses verrous, jusqu'à ce que le
 * test la laisse se terminer.
 */
@TestConfiguration(proxyBeanMethods = false)
public class CommitFault {
  private static final String RECEIPTS = "import_file_receipt";

  private static final AtomicBoolean ARMED = new AtomicBoolean();
  private static final AtomicBoolean LOST = new AtomicBoolean();
  private static final AtomicInteger REFUSED_READS = new AtomicInteger();
  private static volatile boolean commitForReal = true;
  private static volatile boolean unreadable;
  private static volatile Runnable afterwards = () -> {};
  private static volatile boolean delayed;
  private static volatile boolean commitOnReread;
  private static volatile @Nullable Pending pending;
  private static final AtomicInteger READS_DURING_COMMIT = new AtomicInteger();
  private static final AtomicInteger REREAD_ERROR = new AtomicInteger();

  public static void reset() {
    Pending open = pending;
    if (open != null) {
      open.complete();
    }
    pending = null;
    delayed = false;
    commitOnReread = false;
    READS_DURING_COMMIT.set(0);
    REREAD_ERROR.set(0);
    ARMED.set(false);
    LOST.set(false);
    REFUSED_READS.set(0);
    unreadable = false;
    afterwards = () -> {};
  }

  /**
   * Arme la panne.
   *
   * @param committed vrai : la transaction est validée puis la réponse perdue ; faux : annulée
   * @param receiptsUnreadable les requêtes sur les reçus échouent ensuite
   * @param then exécuté après la validation ou l'annulation, avant l'exception
   */
  public static void arm(boolean committed, boolean receiptsUnreadable, Runnable then) {
    reset();
    commitForReal = committed;
    unreadable = receiptsUnreadable;
    afterwards = then;
    ARMED.set(true);
  }

  /**
   * Arme un {@code COMMIT} qui se termine après la coupure côté client.
   *
   * @param onReread vrai : le {@code COMMIT} se termine dès que la relecture des reçus a rendu son
   *     résultat ou attend un verrou dans le serveur ; faux : il reste en cours jusqu'à {@link
   *     #completeCommit()} et la relecture n'attend ses verrous qu'une seconde
   */
  public static void armPending(boolean onReread) {
    reset();
    delayed = true;
    commitOnReread = onReread;
    ARMED.set(true);
  }

  /**
   * Termine le {@code COMMIT} resté en cours (sans effet s'il l'est déjà) et vérifie son succès.
   */
  public static void completeCommit() {
    Pending open = pending;
    if (open == null) {
      throw new IllegalStateException("aucun COMMIT en cours");
    }
    open.complete();
    SQLException failure = open.failure;
    if (failure != null) {
      throw new IllegalStateException("COMMIT retardé en échec", failure);
    }
  }

  /** Requêtes sur les reçus commencées pendant que le {@code COMMIT} était en cours. */
  public static int readsDuringCommit() {
    return READS_DURING_COMMIT.get();
  }

  /** Code d'erreur MariaDB de la dernière relecture en échec, 0 sinon. */
  public static int rereadError() {
    return REREAD_ERROR.get();
  }

  /** La panne a-t-elle eu lieu ? */
  public static boolean fired() {
    return LOST.get();
  }

  /** Requêtes sur les reçus refusées après la panne. */
  public static int refusedReads() {
    return REFUSED_READS.get();
  }

  @Bean
  static BeanPostProcessor commitFault() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds) {
          return Proxy.newProxyInstance(
              CommitFault.class.getClassLoader(),
              new Class<?>[] {DataSource.class, AutoCloseable.class},
              (proxy, method, args) -> {
                Object result = invoke(method, ds, args);
                return result instanceof Connection c ? connection(c) : result;
              });
        }
        return bean;
      }
    };
  }

  private static Connection connection(Connection target) {
    AtomicBoolean inserted = new AtomicBoolean();
    AtomicBoolean cut = new AtomicBoolean();
    return (Connection)
        Proxy.newProxyInstance(
            CommitFault.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              if (cut.get() && method.getDeclaringClass() != Object.class) {
                // Connexion perdue : le client ne peut plus rien faire sur la transaction.
                return switch (method.getName()) {
                  case "close" -> null;
                  case "isClosed" -> true;
                  default -> throw new SQLException("connexion perdue (test)", "08S01");
                };
              }
              if ("commit".equals(method.getName())
                  && inserted.get()
                  && ARMED.compareAndSet(true, false)) {
                if (delayed) {
                  cut.set(true);
                  Pending open = new Pending(target);
                  pending = open;
                  LOST.set(true);
                  if (commitOnReread) {
                    open.commitWhenWaitedFor();
                  }
                  throw new SQLException("réponse au COMMIT perdue (test)", "08S01");
                }
                if (commitForReal) {
                  target.commit();
                } else {
                  target.rollback();
                }
                afterwards.run();
                LOST.set(true);
                throw new SQLException("réponse au COMMIT perdue (test)", "08S01");
              }
              if (args != null && args.length > 0 && args[0] instanceof String sql) {
                watch(sql, inserted);
              }
              Object result = invoke(method, target, args);
              Pending open = pending;
              if (open != null
                  && result instanceof PreparedStatement ps
                  && args != null
                  && args[0] instanceof String sql
                  && sql.toLowerCase(Locale.ROOT).contains(RECEIPTS)) {
                return reread(ps, target, open);
              }
              return result instanceof Statement s && "createStatement".equals(method.getName())
                  ? statement(s, inserted)
                  : result;
            });
  }

  /** Relecture des reçus après la coupure, attente de verrou bornée par la session du test. */
  private static PreparedStatement reread(
      PreparedStatement target, Connection connection, Pending open) {
    return (PreparedStatement)
        Proxy.newProxyInstance(
            CommitFault.class.getClassLoader(),
            new Class<?>[] {PreparedStatement.class},
            (proxy, method, args) -> {
              if (!method.getName().startsWith("execute")) {
                return invoke(method, target, args);
              }
              if (!open.done.get()) {
                READS_DURING_COMMIT.incrementAndGet();
              }
              lockWait(connection, commitOnReread ? "30" : "1");
              try {
                return invoke(method, target, args);
              } catch (SQLException e) {
                REREAD_ERROR.set(e.getErrorCode());
                throw e;
              } finally {
                lockWait(connection, "DEFAULT");
                if (commitOnReread) {
                  open.complete();
                }
              }
            });
  }

  private static void lockWait(Connection connection, String seconds) throws SQLException {
    try (Statement s = connection.createStatement()) {
      s.execute("SET SESSION innodb_lock_wait_timeout = " + seconds);
    }
  }

  /** Transaction dont le {@code COMMIT} n'est pas encore terminé. */
  private static final class Pending {
    private final Connection connection;
    private final AtomicBoolean done = new AtomicBoolean();
    private volatile @Nullable SQLException failure;

    private Pending(Connection connection) {
      this.connection = connection;
    }

    synchronized void complete() {
      if (done.get()) {
        return;
      }
      try (connection) {
        connection.commit();
      } catch (SQLException e) {
        failure = e;
      }
      done.set(true);
    }

    /** Termine le {@code COMMIT} dès qu'une lecture des reçus attend un verrou dans le serveur. */
    void commitWhenWaitedFor() {
      Thread.ofVirtual()
          .start(() -> {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
            while (!done.get() && System.nanoTime() < deadline) {
              if (AttachmentDatabase.count(
                      "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state ="
                          + " 'LOCK WAIT' AND trx_query LIKE '%import_file_receipt%'")
                  > 0) {
                complete();
              } else {
                // InnoDB ne rafraîchit INNODB_TRX qu'après 100 ms sans lecture.
                try {
                  TimeUnit.MILLISECONDS.sleep(150);
                } catch (InterruptedException e) {
                  return;
                }
              }
            }
          });
    }
  }

  private static Statement statement(Statement target, AtomicBoolean inserted) {
    return (Statement)
        Proxy.newProxyInstance(
            CommitFault.class.getClassLoader(),
            new Class<?>[] {Statement.class},
            (proxy, method, args) -> {
              if (args != null && args.length > 0 && args[0] instanceof String sql) {
                watch(sql, inserted);
              }
              return invoke(method, target, args);
            });
  }

  private static void watch(String sql, AtomicBoolean inserted) throws SQLException {
    String lower = sql.strip().toLowerCase(Locale.ROOT);
    if (!lower.contains(RECEIPTS)) {
      return;
    }
    if (LOST.get() && unreadable) {
      REFUSED_READS.incrementAndGet();
      throw new SQLException("reçus illisibles (test)", "08S01");
    }
    if (lower.startsWith("insert")) {
      inserted.set(true);
    }
  }

  private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }
}
