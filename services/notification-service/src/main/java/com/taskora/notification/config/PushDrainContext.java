package com.taskora.notification.config;

import com.taskora.notification.adapter.out.persistence.DatabaseStartupCheck;
import com.taskora.notification.adapter.out.persistence.JdbcPushSubscriptions;
import com.taskora.notification.adapter.out.persistence.JdbcUnitOfWork;
import com.taskora.notification.adapter.out.push.PushAdapterConfiguration;
import com.taskora.notification.application.port.out.PushSubscriptionPort;
import com.taskora.notification.application.port.out.UnitOfWorkPort;
import javax.sql.DataSource;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Contexte minimal de {@code --notification.push-drain} : base et envoi Web Push, sans serveur web,
 * sans relais planifié et sans migration.
 *
 * <p>Exclu du balayage du contexte complet.
 */
@Configuration(proxyBeanMethods = false)
@Import({
  PropertiesConfig.class,
  PersistenceConfig.class,
  PushConfig.class,
  PushAdapterConfiguration.class,
  PushDeliveryConfig.class
})
class PushDrainContext {

  /** Refuse un {@code sql_mode} non strict avant toute écriture. */
  @Bean
  @DependsOnDatabaseInitialization
  JdbcClient jdbcClient(DataSource dataSource) {
    JdbcClient jdbc = JdbcClient.create(dataSource);
    new DatabaseStartupCheck(jdbc).verify();
    return jdbc;
  }

  @Bean
  UnitOfWorkPort unitOfWork(DataSource dataSource) {
    return new JdbcUnitOfWork(new DataSourceTransactionManager(dataSource));
  }

  @Bean
  PushSubscriptionPort pushSubscriptions(JdbcClient jdbc) {
    return new JdbcPushSubscriptions(jdbc);
  }
}
