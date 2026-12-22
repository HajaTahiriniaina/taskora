package com.taskora.notification.config;

import com.taskora.notification.adapter.out.persistence.JdbcInvariantQuery;
import com.taskora.notification.application.port.in.VerifyNotificationInvariantsUseCase;
import com.taskora.notification.application.port.out.InvariantQueryPort;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Contexte minimal de {@code --notification.verify} (N-ADR-11 point 4) : configuration validée et
 * base de données en lecture seule, sans serveur web, sans client Web Push et sans migration.
 *
 * <p>Exclu du balayage du contexte complet (second {@code DataSource}).
 */
@Configuration(proxyBeanMethods = false)
@Import(PropertiesConfig.class)
class VerifyContext {

  /** Pool de lecture seule : la session refuse toute écriture. */
  @Bean(destroyMethod = "close")
  HikariDataSource verifyDataSource(NotificationProperties properties) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(properties.dbUrl());
    config.setUsername(properties.dbUser());
    config.setPassword(properties.dbPassword());
    config.setPoolName("notification-verify");
    config.setMaximumPoolSize(2);
    config.setConnectionInitSql("SET SESSION TRANSACTION READ ONLY");
    return new HikariDataSource(config);
  }

  /** Les migrations connues doivent toutes être appliquées ; la commande ne migre jamais. */
  @Bean
  Runnable schemaValidation(NotificationProperties properties) {
    return () ->
        Flyway.configure()
            .dataSource(properties.dbUrl(), properties.dbUser(), properties.dbPassword())
            .schemas("notification")
            .defaultSchema("notification")
            .createSchemas(false)
            .locations("classpath:db/migration")
            .load()
            .validate();
  }

  @Bean
  VerifyNotificationInvariantsUseCase verifyInvariants(DataSource dataSource) {
    InvariantQueryPort query = new JdbcInvariantQuery(JdbcClient.create(dataSource));
    return query::counters;
  }
}
