package com.taskora.attachment.config;

import com.taskora.attachment.adapter.out.persistence.JdbcInvariantQuery;
import com.taskora.attachment.application.port.in.VerifyAttachmentInvariantsUseCase;
import com.taskora.attachment.application.port.out.InvariantQueryPort;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Contexte minimal de {@code --attachment.verify} (A-ATT-15) : configuration validée et base de
 * données en lecture seule, sans serveur web, sans client S3 et sans migration. Exclu du balayage
 * du contexte complet (second {@code DataSource}).
 */
@Configuration(proxyBeanMethods = false)
@Import(PropertiesConfig.class)
class VerifyContext {

  /**
   * Pool de lecture seule : la session refuse toute écriture.
   *
   * @param properties configuration validée
   * @return {@code DataSource}
   */
  @Bean(destroyMethod = "close")
  HikariDataSource verifyDataSource(AttachmentProperties properties) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(properties.dbUrl());
    config.setUsername(properties.dbUser());
    config.setPassword(properties.dbPassword());
    config.setPoolName("attachment-verify");
    config.setMaximumPoolSize(2);
    config.setConnectionInitSql("SET SESSION TRANSACTION READ ONLY");
    return new HikariDataSource(config);
  }

  /**
   * Vérification du schéma : les migrations connues doivent toutes être appliquées ; la commande ne
   * migre jamais.
   *
   * @param properties configuration validée
   * @return vérification, qui échoue si une migration est en attente
   */
  @Bean
  Runnable schemaValidation(AttachmentProperties properties) {
    return () ->
        Flyway.configure()
            .dataSource(properties.dbUrl(), properties.dbUser(), properties.dbPassword())
            .schemas("attachment")
            .defaultSchema("attachment")
            .createSchemas(false)
            .locations("classpath:db/migration")
            .load()
            .validate();
  }

  /**
   * Compteurs d'invariants.
   *
   * @param dataSource base en lecture seule
   * @return cas d'utilisation
   */
  @Bean
  VerifyAttachmentInvariantsUseCase verifyInvariants(DataSource dataSource) {
    InvariantQueryPort query = new JdbcInvariantQuery(JdbcClient.create(dataSource));
    return query::counters;
  }
}
