package com.taskora.board.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Compte les lignes réellement lues de chaque résultat qui porte une description. */
@TestConfiguration(proxyBeanMethods = false)
public class DescriptionProbe {
  private static final List<AtomicInteger> RESULTS = new CopyOnWriteArrayList<>();

  public static void reset() {
    RESULTS.clear();
  }

  public static List<Integer> rows() {
    return RESULTS.stream().map(AtomicInteger::get).toList();
  }

  @Bean
  static BeanPostProcessor descriptionProbe() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds) {
          return Proxy.newProxyInstance(
              DescriptionProbe.class.getClassLoader(),
              new Class<?>[] {DataSource.class, AutoCloseable.class},
              (proxy, method, args) -> wrap(invoke(method, ds, args)));
        }
        return bean;
      }
    };
  }

  private static Object invoke(Method method, Object target, Object[] args) throws Throwable {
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
            DescriptionProbe.class.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, args) -> wrap(invoke(method, value, args)));
      }
    }
    return value;
  }

  private static Object resultSet(ResultSet rs) throws SQLException {
    ResultSetMetaData meta = rs.getMetaData();
    boolean text = false;
    for (int i = 1; i <= meta.getColumnCount(); i++) {
      text |= "description".equals(meta.getColumnLabel(i).toLowerCase(Locale.ROOT));
    }
    AtomicInteger rows = new AtomicInteger();
    if (text) {
      RESULTS.add(rows);
    }
    return Proxy.newProxyInstance(
        DescriptionProbe.class.getClassLoader(),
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
