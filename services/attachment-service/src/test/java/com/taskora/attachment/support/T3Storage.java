package com.taskora.attachment.support;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import com.taskora.attachment.application.port.out.StorageUnavailableException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.function.Consumer;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Pannes et sondes du port de stockage pour les tests de T3 : les méthodes nommées par {@link
 * #failing(String...)} lèvent {@link StorageUnavailableException}, {@link #probe(Consumer)} est
 * appelée (nom de méthode) dans le fil du service avant chaque appel.
 */
@TestConfiguration(proxyBeanMethods = false)
public class T3Storage {
  /** Méthodes de lecture du contenu d'un objet. */
  public static final String[] READS = {"read", "openStream", "download"};

  private static volatile Set<String> failing = Set.of();
  private static volatile Consumer<String> probe = m -> {};

  /** Retire pannes et sonde. */
  public static void reset() {
    failing = Set.of();
    probe = m -> {};
  }

  /** Les méthodes nommées échouent. */
  public static void failing(String... methods) {
    failing = Set.of(methods);
  }

  /** Sonde appelée avant chaque appel au port. */
  public static void probe(Consumer<String> action) {
    probe = action;
  }

  @Bean
  static BeanPostProcessor t3StorageFaults() {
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
