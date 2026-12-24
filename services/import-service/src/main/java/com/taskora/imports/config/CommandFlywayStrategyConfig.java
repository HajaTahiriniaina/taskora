package com.taskora.imports.config;

import com.taskora.imports.adapter.out.persistence.DatabaseStartupCheck;
import javax.sql.DataSource;
import org.flywaydb.core.api.output.ValidateResult;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Flyway pour {@code --import.trello} : le schéma est validé, jamais migré (I-ADR-13 point 4). Sans
 * {@code @Configuration} : hors du balayage des composants, ajoutée aux sources de la seule
 * commande, où elle prime sur la stratégie de migration du service.
 */
public class CommandFlywayStrategyConfig {

  @Bean
  @Primary
  FlywayMigrationStrategy validateOnlyMigrationStrategy(DataSource dataSource) {
    DatabaseStartupCheck check = new DatabaseStartupCheck(JdbcClient.create(dataSource));
    return flyway -> {
      check.verifySqlMode();
      ValidateResult result = flyway.validateWithResult();
      if (!result.validationSuccessful) {
        throw new ConfigurationException(
            "Schéma import non à jour : la commande ne migre pas. Démarrer le service.");
      }
    };
  }
}
