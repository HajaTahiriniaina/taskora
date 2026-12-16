package com.taskora.notification.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Compteur de requêtes SQL côté service (SC-NOTIF-023) : enveloppe la {@code DataSource} par des
 * mandataires JDK (aucune dépendance de test ajoutée) qui notent chaque <b>exécution</b> d'une
 * requête ({@code execute*}), jamais les paramètres. Les compteurs sont statiques : {@link
 * #reset()} avant chaque requête mesurée.
 */
@TestConfiguration(proxyBeanMethods = false)
public class SqlInstrumentation {
  private static final List<String> STATEMENTS = Collections.synchronizedList(new ArrayList<>());

  /** Remet le compteur à zéro. */
  public static void reset() {
    STATEMENTS.clear();
  }

  /** Requêtes SQL exécutées depuis le dernier {@link #reset()}. */
  public static List<String> statements() {
    synchronized (STATEMENTS) {
      return List.copyOf(STATEMENTS);
    }
  }

  /** Requêtes qui citent la table {@code notification} (hors lecture du compte courant). */
  public static List<String> notificationStatements() {
    return statements().stream()
        .filter(s -> s.toLowerCase(Locale.ROOT).matches("(?s).*\\bnotification\\b.*"))
        .toList();
  }

  @Bean
  static BeanPostProcessor sqlInstrumentation() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds) {
          return Proxy.newProxyInstance(
              bean.getClass().getClassLoader(),
              new Class<?>[] {DataSource.class, AutoCloseable.class},
              (proxy, method, args) -> {
                Object result = invoke(ds, method, args);
                if (result instanceof Connection c && "getConnection".equals(method.getName())) {
                  return connection(c);
                }
                return result;
              });
        }
        return bean;
      }
    };
  }

  private static Connection connection(Connection real) {
    return (Connection)
        Proxy.newProxyInstance(
            Connection.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              Object result = invoke(real, method, args);
              String name = method.getName();
              if (result instanceof PreparedStatement ps
                  && ("prepareStatement".equals(name) || "prepareCall".equals(name))) {
                return prepared(ps, (String) args[0]);
              }
              if (result instanceof Statement st && "createStatement".equals(name)) {
                return statement(st);
              }
              return result;
            });
  }

  private static PreparedStatement prepared(PreparedStatement real, String sql) {
    return (PreparedStatement)
        Proxy.newProxyInstance(
            PreparedStatement.class.getClassLoader(),
            new Class<?>[] {PreparedStatement.class},
            (proxy, method, args) -> {
              if (method.getName().startsWith("execute")) {
                STATEMENTS.add(sql);
              }
              return invoke(real, method, args);
            });
  }

  private static Statement statement(Statement real) {
    return (Statement)
        Proxy.newProxyInstance(
            Statement.class.getClassLoader(),
            new Class<?>[] {Statement.class},
            (proxy, method, args) -> {
              if (method.getName().startsWith("execute")
                  && args != null
                  && args.length > 0
                  && args[0] instanceof String sql) {
                STATEMENTS.add(sql);
              }
              return invoke(real, method, args);
            });
  }

  private static Object invoke(Object target, java.lang.reflect.Method method, Object[] args)
      throws Throwable {
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    }
  }
}
