package com.taskora.notification.config;

import com.taskora.notification.adapter.out.persistence.DatabaseStartupCheck;
import com.taskora.notification.adapter.out.persistence.LegacyClock;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Base de données (N-ADR-1 point 3) : une seule {@code DataSource}, compte {@code notification},
 * base par défaut {@code taskora}, construite à partir de la configuration <b>validée</b>.
 */
@Configuration(proxyBeanMethods = false)
public class PersistenceConfig {

  @Bean
  DataSource dataSource(NotificationProperties properties) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(properties.dbUrl());
    config.setUsername(properties.dbUser());
    config.setPassword(properties.dbPassword());
    config.setPoolName("notification");
    return new HikariDataSource(config);
  }

  /**
   * Le contrôle de {@code sql_mode} précède toute migration Flyway. Il est construit sur la {@code
   * DataSource}, et non sur le bean {@code JdbcClient}, qui dépend de Flyway (cycle).
   */
  @Bean
  FlywayMigrationStrategy flywayMigrationStrategy(DataSource dataSource) {
    DatabaseStartupCheck check = new DatabaseStartupCheck(JdbcClient.create(dataSource));
    return flyway -> {
      check.verify();
      flyway.migrate();
    };
  }

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  LegacyClock legacyClock(Clock clock, NotificationProperties properties) {
    return new LegacyClock(clock, properties.legacyZone());
  }
}
