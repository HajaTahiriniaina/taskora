package com.taskora.imports.config;

import com.taskora.imports.adapter.out.persistence.DatabaseStartupCheck;
import com.taskora.imports.adapter.out.persistence.JdbcKnownUsers;
import com.taskora.imports.adapter.out.persistence.LegacyClock;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.pool.HikariPool;
import java.sql.SQLException;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Une seule {@code DataSource} (compte {@code import}, base par défaut {@code taskora}), construite
 * à partir de la configuration validée.
 */
@Configuration(proxyBeanMethods = false)
public class PersistenceConfig {
  private static final String NO_RIGHTS = "Le compte import n'a pas les droits attendus.";

  /** Accès à une base refusé à un compte reconnu. */
  private static final int DATABASE_ACCESS_DENIED = 1044;

  @Bean
  DataSource dataSource(ImportProperties properties) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(properties.dbUrl());
    config.setUsername(properties.dbUser());
    config.setPassword(properties.dbPassword());
    config.setPoolName("import");
    try {
      return new HikariDataSource(config);
    } catch (HikariPool.PoolInitializationException e) {
      for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
        if (cause instanceof SQLException sql && sql.getErrorCode() == DATABASE_ACCESS_DENIED) {
          throw new ConfigurationException(NO_RIGHTS);
        }
      }
      throw e;
    }
  }

  /** Les contrôles précèdent toute migration Flyway. */
  @Bean
  FlywayMigrationStrategy flywayMigrationStrategy(DataSource dataSource) {
    DatabaseStartupCheck check = new DatabaseStartupCheck(JdbcClient.create(dataSource));
    return flyway -> {
      check.verifySqlMode();
      if (!check.canReadImportFiles()) {
        throw new ConfigurationException(NO_RIGHTS);
      }
      flyway.migrate();
    };
  }

  @Bean
  LegacyClock legacyClock(ImportProperties properties) {
    return new LegacyClock(Clock.systemUTC(), properties.legacyZone());
  }

  @Bean
  JdbcKnownUsers knownUsers(JdbcClient jdbc) {
    return new JdbcKnownUsers(jdbc);
  }
}
