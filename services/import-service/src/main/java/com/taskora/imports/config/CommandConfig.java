package com.taskora.imports.config;

import com.taskora.imports.adapter.in.cli.ImportCommandRunner;
import com.taskora.imports.adapter.out.persistence.JdbcFileInvariants;
import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import com.taskora.imports.application.port.in.VerifyImportInvariantsUseCase;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.UserDirectoryPort;
import com.taskora.imports.application.port.out.VerifyFileInvariantsPort;
import com.taskora.imports.domain.model.TrelloImportCommand;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.PrintStream;
import java.util.OptionalLong;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Assemblage des commandes (I-ADR-13). Utilisée telle quelle, c'est le contexte minimal de {@code
 * --import.verify} : configuration validée et base en lecture seule, sans serveur web ni migration.
 * Sans {@code @Configuration} : hors du balayage des composants (seconde {@code DataSource}).
 */
@Import(PropertiesConfig.class)
public class CommandConfig {

  @Bean(destroyMethod = "close")
  HikariDataSource verifyDataSource(ImportProperties properties) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(properties.dbUrl());
    config.setUsername(properties.dbUser());
    config.setPassword(properties.dbPassword());
    config.setPoolName("import-verify");
    config.setMaximumPoolSize(1);
    config.setConnectionInitSql("SET SESSION TRANSACTION READ ONLY");
    return new HikariDataSource(config);
  }

  /** Les migrations connues doivent toutes être appliquées ; la commande ne migre jamais. */
  @Bean
  Runnable schemaValidation(ImportProperties properties) {
    return () ->
        Flyway.configure()
            .dataSource(properties.dbUrl(), properties.dbUser(), properties.dbPassword())
            .schemas("import")
            .defaultSchema("import")
            .createSchemas(false)
            .locations("classpath:db/migration")
            .load()
            .validate();
  }

  @Bean
  VerifyImportInvariantsUseCase verifyInvariants(DataSource dataSource) {
    VerifyFileInvariantsPort query = new JdbcFileInvariants(JdbcClient.create(dataSource));
    return query::counters;
  }

  static ImportCommandRunner importRunner(
      BeanFactory beans, TitleRecorder titles, PrintStream out) {
    UserDirectoryPort users = beans.getBean(UserDirectoryPort.class);
    return new ImportCommandRunner(
        beans.getBean(ImportTrelloExportUseCase.class),
        email ->
            users
                .findByEmail(email)
                .map(user -> OptionalLong.of(user.id()))
                .orElseGet(OptionalLong::empty),
        titles::title,
        out);
  }

  /**
   * Retient le titre du tableau envoyé à board-service, que le résultat du cas d'utilisation ne
   * porte pas : la ligne « Tableau #… » l'affiche.
   */
  static final class TitleRecorder implements BeanPostProcessor {
    private String title = "";

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
      if (!(bean instanceof BoardImportPort board)) {
        return bean;
      }
      return (BoardImportPort)
          (TrelloImportCommand command) -> {
            title = command.board().title();
            return board.apply(command);
          };
    }

    String title() {
      return title;
    }
  }
}
