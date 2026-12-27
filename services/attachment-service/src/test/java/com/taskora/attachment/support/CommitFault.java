package com.taskora.attachment.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Issue inconnue d'un {@code COMMIT} (B1) : le premier {@code commit} d'une connexion qui a inséré
 * un reçu est réellement exécuté (ou annulé) sur MariaDB, puis une exception de coupure est levée.
 * Option : les requêtes suivantes sur les reçus échouent (relecture impossible).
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

  public static void reset() {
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
    return (Connection)
        Proxy.newProxyInstance(
            CommitFault.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              if ("commit".equals(method.getName())
                  && inserted.get()
                  && ARMED.compareAndSet(true, false)) {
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
              return result instanceof Statement s && "createStatement".equals(method.getName())
                  ? statement(s, inserted)
                  : result;
            });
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
