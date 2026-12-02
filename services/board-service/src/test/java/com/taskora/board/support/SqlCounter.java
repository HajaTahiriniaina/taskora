package com.taskora.board.support;

import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.listener.MethodExecutionContext;
import net.ttddyy.dsproxy.listener.MethodExecutionListener;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Compteur de requêtes SQL (datasource-proxy, B-ADR-8) : la DataSource de board-service est
 * enveloppée ; chaque requête exécutée (lot compris) est comptée.
 */
@TestConfiguration(proxyBeanMethods = false)
public class SqlCounter {
  private static final AtomicInteger QUERIES = new AtomicInteger();
  private static final java.util.List<String> STATEMENTS =
      java.util.Collections.synchronizedList(new java.util.ArrayList<>());

  /** Marqueurs de transaction du journal {@link #journal()}. */
  public static final String BEGIN = "-- BEGIN";

  public static final String COMMIT = "-- COMMIT";
  public static final String ROLLBACK = "-- ROLLBACK";

  private static final java.util.List<String> JOURNAL =
      java.util.Collections.synchronizedList(new java.util.ArrayList<>());

  public static void reset() {
    QUERIES.set(0);
    STATEMENTS.clear();
    JOURNAL.clear();
  }

  /**
   * Requêtes exécutées depuis le dernier reset, dans l'ordre, entrecoupées des marqueurs {@link
   * #BEGIN}, {@link #COMMIT} et {@link #ROLLBACK} (début et fin des transactions JDBC). Sans
   * concurrence, c'est l'ordre exact des instructions de chaque transaction.
   */
  public static java.util.List<String> journal() {
    synchronized (JOURNAL) {
      return java.util.List.copyOf(JOURNAL);
    }
  }

  /** Textes SQL exécutés depuis le dernier reset. */
  public static java.util.List<String> statements() {
    synchronized (STATEMENTS) {
      return java.util.List.copyOf(STATEMENTS);
    }
  }

  public static int count() {
    return QUERIES.get();
  }

  @Bean
  static BeanPostProcessor countingDataSource() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds) {
          QueryExecutionListener listener =
              new QueryExecutionListener() {
                @Override
                public void beforeQuery(
                    net.ttddyy.dsproxy.ExecutionInfo execInfo,
                    java.util.List<net.ttddyy.dsproxy.QueryInfo> queryInfoList) {
                  // rien
                }

                @Override
                public void afterQuery(
                    net.ttddyy.dsproxy.ExecutionInfo execInfo,
                    java.util.List<net.ttddyy.dsproxy.QueryInfo> queryInfoList) {
                  QUERIES.addAndGet(Math.max(1, queryInfoList.size()));
                  queryInfoList.forEach(q -> {
                    STATEMENTS.add(q.getQuery());
                    JOURNAL.add(q.getQuery());
                  });
                }
              };
          MethodExecutionListener transactions =
              new MethodExecutionListener() {
                @Override
                public void beforeMethod(MethodExecutionContext context) {
                  // rien
                }

                @Override
                public void afterMethod(MethodExecutionContext context) {
                  if (!(context.getTarget() instanceof java.sql.Connection)) {
                    return;
                  }
                  String method = context.getMethod().getName();
                  Object[] args = context.getMethodArgs();
                  if ("setAutoCommit".equals(method)
                      && args.length == 1
                      && Boolean.FALSE.equals(args[0])) {
                    JOURNAL.add(BEGIN);
                  } else if ("commit".equals(method)) {
                    JOURNAL.add(COMMIT);
                  } else if ("rollback".equals(method)) {
                    JOURNAL.add(ROLLBACK);
                  }
                }
              };
          return ProxyDataSourceBuilder.create(ds)
              .name("board-count")
              .listener(listener)
              .methodListener(transactions)
              .build();
        }
        return bean;
      }
    };
  }
}
