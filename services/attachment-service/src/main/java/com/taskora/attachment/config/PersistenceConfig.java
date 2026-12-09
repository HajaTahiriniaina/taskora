package com.taskora.attachment.config;

import com.taskora.attachment.adapter.out.persistence.DatabaseStartupCheck;
import com.taskora.attachment.adapter.out.persistence.JdbcUnitOfWork;
import com.taskora.attachment.adapter.out.persistence.LegacyClock;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Base de données (A-ATT-1 point 3) : une seule {@code DataSource}, compte {@code attachment}, base
 * par défaut {@code taskora}, construite à partir de la configuration <b>validée</b> (aucune
 * connexion avant {@link ConfigurationGuard}).
 */
@Configuration(proxyBeanMethods = false)
public class PersistenceConfig {

  /**
   * Pool de connexions.
   *
   * @param properties configuration validée
   * @return {@code DataSource} Hikari
   */
  @Bean
  public DataSource dataSource(AttachmentProperties properties) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(properties.dbUrl());
    config.setUsername(properties.dbUser());
    config.setPassword(properties.dbPassword());
    config.setPoolName("attachment");
    return new HikariDataSource(config);
  }

  /**
   * Contrôle de {@code sql_mode} au démarrage (refus sans {@code STRICT_TRANS_TABLES}).
   *
   * @param jdbc accès JDBC
   * @return contrôle exécuté
   */
  @Bean
  public DatabaseStartupCheck databaseStartupCheck(JdbcClient jdbc) {
    DatabaseStartupCheck check = new DatabaseStartupCheck(jdbc);
    check.verify();
    return check;
  }

  /**
   * Stratégie de migration : le contrôle de {@code sql_mode} précède toute migration Flyway
   * (A-ATT-1 point 3). Le contrôle est construit sur la {@code DataSource} (et non sur le bean
   * {@code JdbcClient}, qui dépend de Flyway : cycle).
   *
   * @param dataSource base de données
   * @return stratégie exécutant le contrôle puis la migration
   */
  @Bean
  public FlywayMigrationStrategy flywayMigrationStrategy(DataSource dataSource) {
    DatabaseStartupCheck check = new DatabaseStartupCheck(JdbcClient.create(dataSource));
    return flyway -> {
      check.verify();
      flyway.migrate();
    };
  }

  /**
   * Unité de travail transactionnelle.
   *
   * @param transactionManager gestionnaire de transactions JDBC
   * @return unité de travail
   */
  @Bean
  public JdbcUnitOfWork unitOfWork(PlatformTransactionManager transactionManager) {
    return new JdbcUnitOfWork(transactionManager);
  }

  /**
   * Horloge murale de l'historique ({@code LEGACY_ZONE}).
   *
   * @param properties configuration validée
   * @return horloge
   */
  @Bean
  public LegacyClock legacyClock(AttachmentProperties properties) {
    return new LegacyClock(Clock.systemUTC(), properties.legacyZone());
  }
}
