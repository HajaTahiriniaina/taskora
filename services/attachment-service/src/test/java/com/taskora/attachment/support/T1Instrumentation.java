package com.taskora.attachment.support;

import com.taskora.attachment.application.port.out.ObjectStoragePort;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.sql.DataSource;
import net.ttddyy.dsproxy.ExecutionInfo;
import net.ttddyy.dsproxy.QueryInfo;
import net.ttddyy.dsproxy.listener.QueryExecutionListener;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Instrumentation des tests de T1 : (1) compteur de requêtes SQL (datasource-proxy), pour prouver
 * « une requête de nom par diffusion », « 0 requête avant la garde de clé » et « même nombre de
 * requêtes pour inexistant et non-membre » ; (2) enregistreur du port de stockage, pour prouver
 * « 0 appel au stockage sur un refus ». Les compteurs sont statiques : remis à zéro par {@link
 * #reset()} avant chaque requête mesurée.
 */
@TestConfiguration(proxyBeanMethods = false)
public class T1Instrumentation {
  private static final List<String> STATEMENTS = Collections.synchronizedList(new ArrayList<>());
  private static final List<String> STORAGE_CALLS = Collections.synchronizedList(new ArrayList<>());

  /** Remet les deux compteurs à zéro. */
  public static void reset() {
    STATEMENTS.clear();
    STORAGE_CALLS.clear();
  }

  /** Requêtes SQL exécutées depuis le dernier {@link #reset()}. */
  public static List<String> statements() {
    synchronized (STATEMENTS) {
      return List.copyOf(STATEMENTS);
    }
  }

  /** Nombre de requêtes SQL. */
  public static int sqlCount() {
    return statements().size();
  }

  /** Requêtes SQL qui lisent la table {@code attachment} (hors recherche de l'utilisateur). */
  public static List<String> attachmentStatements() {
    return statements().stream()
        .filter(s -> s.toLowerCase(java.util.Locale.ROOT).contains("attachment"))
        .toList();
  }

  /** Appels au port de stockage (nom de méthode seulement, jamais de clé) depuis le reset. */
  public static List<String> storageCalls() {
    synchronized (STORAGE_CALLS) {
      return List.copyOf(STORAGE_CALLS);
    }
  }

  @Bean
  static BeanPostProcessor instrumentation() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource ds) {
          QueryExecutionListener listener =
              new QueryExecutionListener() {
                @Override
                public void beforeQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
                  // rien
                }

                @Override
                public void afterQuery(ExecutionInfo execInfo, List<QueryInfo> queryInfoList) {
                  queryInfoList.forEach(q -> STATEMENTS.add(q.getQuery()));
                }
              };
          return ProxyDataSourceBuilder.create(ds).name("att-t1-count").listener(listener).build();
        }
        if (bean instanceof ObjectStoragePort storage) {
          Class<?>[] interfaces = bean.getClass().getInterfaces();
          return Proxy.newProxyInstance(
              bean.getClass().getClassLoader(),
              interfaces,
              (proxy, method, args) -> {
                if (method.getDeclaringClass() == ObjectStoragePort.class
                    && !"describe".equals(method.getName())) {
                  STORAGE_CALLS.add(method.getName());
                }
                try {
                  return method.invoke(storage, args);
                } catch (InvocationTargetException e) {
                  throw e.getCause();
                }
              });
        }
        return bean;
      }
    };
  }
}
