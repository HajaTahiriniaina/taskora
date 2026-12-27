package com.taskora.imports.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Lignes réellement lues, résultat par résultat (SC-IMPORT-053). */
@TestConfiguration(proxyBeanMethods = false)
public class RowProbe {

  /** Un résultat : colonnes (en minuscules) et lignes parcourues. */
  public record Result(List<String> columns, AtomicInteger rows) {}

  private static final List<Result> RESULTS = new CopyOnWriteArrayList<>();

  public static void reset() {
    RESULTS.clear();
  }

  /** Lignes lues par résultat qui porte la colonne donnée. */
  public static List<Integer> rowsWith(String column) {
    return RESULTS.stream()
        .filter(r -> r.columns().contains(column))
        .map(r -> r.rows().get())
        .toList();
  }

  @Bean
  static BeanPostProcessor rowProbe() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds) {
          return Proxy.newProxyInstance(
              RowProbe.class.getClassLoader(),
              new Class<?>[] {DataSource.class, AutoCloseable.class},
              (proxy, method, args) -> wrap(invoke(method, ds, args)));
        }
        return bean;
      }
    };
  }

  private static Object invoke(java.lang.reflect.Method method, Object target, Object[] args)
      throws Throwable {
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }

  private static Object wrap(Object value) throws SQLException {
    if (value instanceof ResultSet rs) {
      return resultSet(rs);
    }
    for (Class<?> type :
        List.of(
            CallableStatement.class, PreparedStatement.class, Statement.class, Connection.class)) {
      if (type.isInstance(value)) {
        return Proxy.newProxyInstance(
            RowProbe.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> wrap(invoke(method, value, args)));
      }
    }
    return value;
  }

  private static Object resultSet(ResultSet rs) throws SQLException {
    ResultSetMetaData meta = rs.getMetaData();
    List<String> columns = new ArrayList<>();
    for (int i = 1; i <= meta.getColumnCount(); i++) {
      columns.add(meta.getColumnLabel(i).toLowerCase(Locale.ROOT));
    }
    AtomicInteger rows = new AtomicInteger();
    RESULTS.add(new Result(columns, rows));
    return Proxy.newProxyInstance(
        RowProbe.class.getClassLoader(),
        new Class<?>[] {ResultSet.class},
        (proxy, method, args) -> {
          Object result = invoke(method, rs, args);
          if ("next".equals(method.getName()) && Boolean.TRUE.equals(result)) {
            rows.incrementAndGet();
          }
          return result;
        });
  }
}
