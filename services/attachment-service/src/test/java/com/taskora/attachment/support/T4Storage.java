package com.taskora.attachment.support;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.domain.model.StorageKey;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Sonde du port de stockage pour T4 : enregistre les clés transmises (tous les appels), appelle
 * {@link #probe(Consumer)} dans le fil du service avant l'appel, et fait échouer les méthodes
 * nommées par {@link #failing(String...)}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class T4Storage {
  private static final List<Call> CALLS = Collections.synchronizedList(new ArrayList<>());
  private static volatile Set<String> failing = Set.of();
  private static volatile Consumer<String> probe = m -> {};

  /** Appel reçu : méthode et clés. */
  public record Call(String method, List<String> keys) {}

  public static void reset() {
    CALLS.clear();
    failing = Set.of();
    probe = m -> {};
  }

  public static List<Call> calls() {
    synchronized (CALLS) {
      return List.copyOf(CALLS);
    }
  }

  /** Toutes les clés transmises au port, tous appels confondus. */
  public static List<String> keys() {
    return calls().stream().flatMap(c -> c.keys().stream()).toList();
  }

  public static void failing(String... methods) {
    failing = Set.of(methods);
  }

  public static void probe(Consumer<String> action) {
    probe = action;
  }

  private static List<String> keysOf(Object[] args) {
    List<String> out = new ArrayList<>();
    if (args != null) {
      for (Object a : args) {
        if (a instanceof StorageKey k) {
          out.add(k.value());
        } else if (a instanceof Collection<?> c) {
          for (Object o : c) {
            if (o instanceof StorageKey k) {
              out.add(k.value());
            }
          }
        }
      }
    }
    return out;
  }

  @Bean
  static BeanPostProcessor t4StorageProbe() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (!(bean instanceof ObjectStoragePort storage)) {
          return bean;
        }
        return Proxy.newProxyInstance(
            bean.getClass().getClassLoader(),
            new Class<?>[] {ObjectStoragePort.class},
            (proxy, method, args) -> {
              if (method.getDeclaringClass() == ObjectStoragePort.class
                  && !"describe".equals(method.getName())) {
                CALLS.add(new Call(method.getName(), keysOf(args)));
                probe.accept(method.getName());
                if (failing.contains(method.getName())) {
                  throw new StorageUnavailableException(method.getName(), 1, "PanneDeTest", null);
                }
              }
              try {
                return method.invoke(storage, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
      }
    };
  }
}
