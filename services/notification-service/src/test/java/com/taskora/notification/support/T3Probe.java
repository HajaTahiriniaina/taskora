package com.taskora.notification.support;

import com.taskora.notification.application.port.out.PushGatewayPort;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Sonde des envois (SC-NOTIF-033, 040) : connexions JDBC ouvertes au moment d'un envoi et nombre
 * maximal d'envois simultanés, mesurés autour de {@link PushGatewayPort}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class T3Probe {
  private static final AtomicInteger OPEN = new AtomicInteger();
  private static final AtomicInteger IN_FLIGHT = new AtomicInteger();
  private static final AtomicInteger MAX = new AtomicInteger();
  private static final List<Integer> OPEN_AT_SEND = new CopyOnWriteArrayList<>();

  public static void reset() {
    MAX.set(0);
    OPEN_AT_SEND.clear();
  }

  public static int maxInFlight() {
    return MAX.get();
  }

  /** Connexions ouvertes relevées au début de chaque envoi. */
  public static List<Integer> openConnectionsAtSend() {
    return List.copyOf(OPEN_AT_SEND);
  }

  @Bean
  static BeanPostProcessor t3Probe() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource source) {
          return Proxy.newProxyInstance(
              T3Probe.class.getClassLoader(),
              new Class<?>[] {DataSource.class, AutoCloseable.class},
              (proxy, method, args) -> {
                Object result = invoke(source, method, args);
                return result instanceof Connection c ? tracked(c) : result;
              });
        }
        if (bean instanceof PushGatewayPort gateway) {
          return (PushGatewayPort)
              (target, payload, ttl, urgency) -> {
                OPEN_AT_SEND.add(OPEN.get());
                MAX.accumulateAndGet(IN_FLIGHT.incrementAndGet(), Math::max);
                try {
                  return gateway.send(target, payload, ttl, urgency);
                } finally {
                  IN_FLIGHT.decrementAndGet();
                }
              };
        }
        return bean;
      }
    };
  }

  private static Connection tracked(Connection real) {
    OPEN.incrementAndGet();
    boolean[] closed = {false};
    return (Connection)
        Proxy.newProxyInstance(
            T3Probe.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              if ("close".equals(method.getName()) && !closed[0]) {
                closed[0] = true;
                OPEN.decrementAndGet();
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
