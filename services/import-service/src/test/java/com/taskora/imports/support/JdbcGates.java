package com.taskora.imports.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import javax.sql.DataSource;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Portes posées sur la source de données du service : une instruction (ou le {@code COMMIT}) du
 * service attend que le test l'ouvre, ce qui fixe l'ordre de deux requêtes sans délai arbitraire.
 * Les erreurs SQL reçues par le service sont notées dans {@link #errors()} (code et message de
 * MariaDB, début de l'instruction), et {@code innodb_lock_wait_timeout} de ses sessions est réglé
 * par le test.
 */
@TestConfiguration(proxyBeanMethods = false)
public class JdbcGates {
  /** Début des instructions de prise. */
  public static final String CLAIM = "INSERT INTO `import`.file_claim";

  /** Écriture finale d'un fichier copié. */
  public static final String MARK_DONE = "UPDATE taskora.trello_import_file SET status = 'done'";

  /** Suppression des lignes abandonnées. */
  public static final String DELETE_ABANDONED = "DELETE FROM taskora.trello_import_file";

  /** Libération de prises (d'une page ou d'un fichier, quelle que soit sa forme). */
  public static final String RELEASE_ALL = "DELETE FROM `import`.file_claim WHERE file_id";

  /** Validation d'une transaction. */
  public static final String COMMIT = "COMMIT";

  private static final List<Gate> ARMED = new CopyOnWriteArrayList<>();
  private static final List<Gate> ALL = new CopyOnWriteArrayList<>();
  private static final List<String> ERRORS = new CopyOnWriteArrayList<>();
  private static volatile int lockWaitSeconds = 30;

  /** Porte à un seul usage : la première instruction qui correspond s'y arrête. */
  public static final class Gate {
    private final String prefix;
    private final @Nullable Thread only;
    private volatile @Nullable Thread thread;
    private final CountDownLatch arrived = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);

    private Gate(String prefix, @Nullable Thread only) {
      this.prefix = prefix;
      this.only = only;
    }

    /** Attend que le service soit arrêté à la porte. */
    public void awaitArrival() {
      await(arrived, "le service n'a pas atteint : " + prefix);
    }

    /** Fil du service arrêté (ou passé) à cette porte : une requête garde le même fil. */
    public Thread thread() {
      awaitArrival();
      return Objects.requireNonNull(thread);
    }

    public void open() {
      released.countDown();
    }

    private void pass() {
      thread = Thread.currentThread();
      arrived.countDown();
      await(released, "porte jamais ouverte : " + prefix);
    }
  }

  private static void await(CountDownLatch latch, String message) {
    try {
      assertThat(latch.await(60, TimeUnit.SECONDS)).as(message).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  public static Gate gate(String prefix) {
    return arm(new Gate(prefix, null));
  }

  /** Porte réservée à la requête que sert {@code only}. */
  public static Gate gate(String prefix, Thread only) {
    return arm(new Gate(prefix, only));
  }

  private static Gate arm(Gate gate) {
    ALL.add(gate);
    ARMED.add(gate);
    return gate;
  }

  /** Attente de verrou maximale des connexions que le service prendra ensuite. */
  public static void lockWaitTimeout(int seconds) {
    lockWaitSeconds = seconds;
  }

  public static List<String> errors() {
    return ERRORS;
  }

  /** Ouvre tout ce qui reste et oublie les erreurs. */
  public static void reset() {
    ARMED.clear();
    ALL.forEach(Gate::open);
    ALL.clear();
    ERRORS.clear();
    lockWaitSeconds = 30;
  }

  // ------------------------------------------------------------------ observation de la base

  private static long lockWaiting() {
    return ImportDatabase.count(
        "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'");
  }

  /**
   * Attend que {@code request} soit finie ou qu'une transaction attende un verrou ; vrai dans le
   * second cas. Le cache d'INNODB_TRX n'est rafraîchi que s'il n'a pas été lu depuis 100 ms :
   * l'intervalle reste nettement au-dessus.
   */
  public static boolean awaitLockWaitOrEnd(CompletableFuture<?> request) {
    long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    while (!request.isDone()) {
      LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(250));
      if (lockWaiting() > 0) {
        return true;
      }
      assertThat(System.nanoTime()).as("ni fin ni attente de verrou").isLessThan(limit);
    }
    return false;
  }

  /** Attentes de verrou de ligne depuis le démarrage du serveur. */
  public static long rowLockWaits() {
    return Long.parseLong(
        String.valueOf(
            ImportDatabase.query("SHOW GLOBAL STATUS LIKE 'Innodb_row_lock_waits'")
                .getFirst()
                .get("Value")));
  }

  // ------------------------------------------------------------------ source de données

  @Bean
  static BeanPostProcessor jdbcGatesDataSource() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (!(bean instanceof DataSource dataSource)) {
          return bean;
        }
        return Proxy.newProxyInstance(
            JdbcGates.class.getClassLoader(),
            new Class<?>[] {DataSource.class, AutoCloseable.class},
            (proxy, method, args) -> {
              Object result = invoke(method, dataSource, args);
              if (result instanceof Connection connection) {
                try (Statement s = connection.createStatement()) {
                  s.execute("SET SESSION innodb_lock_wait_timeout = " + lockWaitSeconds);
                }
                return connection(connection);
              }
              return result;
            });
      }
    };
  }

  private static Object connection(Connection target) {
    return Proxy.newProxyInstance(
        JdbcGates.class.getClassLoader(),
        new Class<?>[] {Connection.class},
        (proxy, method, args) -> {
          if ("commit".equals(method.getName())) {
            stop(COMMIT);
          }
          Object result = invoke(method, target, args);
          if (result instanceof PreparedStatement statement) {
            return statement(PreparedStatement.class, statement, String.valueOf(args[0]));
          }
          if (result instanceof Statement statement) {
            return statement(Statement.class, statement, null);
          }
          return result;
        });
  }

  private static Object statement(
      Class<? extends Statement> type, Statement target, @Nullable String prepared) {
    return Proxy.newProxyInstance(
        JdbcGates.class.getClassLoader(),
        new Class<?>[] {type},
        (proxy, method, args) -> {
          if (!method.getName().startsWith("execute")) {
            return invoke(method, target, args);
          }
          String sql =
              args != null && args.length > 0 && args[0] instanceof String text
                  ? text
                  : Objects.requireNonNullElse(prepared, "");
          stop(sql);
          try {
            return invoke(method, target, args);
          } catch (SQLException e) {
            ERRORS.add(
                e.getErrorCode()
                    + " "
                    + e.getMessage()
                    + " ["
                    + sql.substring(0, Math.min(60, sql.length()))
                    + "]");
            throw e;
          }
        });
  }

  private static void stop(String sql) {
    for (Gate gate : ARMED) {
      if (sql.startsWith(gate.prefix)
          && (gate.only == null || gate.only.equals(Thread.currentThread()))
          && ARMED.remove(gate)) {
        gate.pass();
        return;
      }
    }
  }

  private static Object invoke(Method method, Object target, Object @Nullable [] args)
      throws Throwable {
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }
}
