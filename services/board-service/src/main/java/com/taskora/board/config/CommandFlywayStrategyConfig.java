package com.taskora.board.config;

import org.flywaydb.core.api.output.ValidateResult;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Flyway en mode ligne de commande (N3, phase-3-board-workorder-t0-t1.md §14.4 U14-C2,
 * board-migration.md §8) : avec {@code --board.verify} ou {@code --board.outbox-drain}, le schéma
 * {@code board} est validé, jamais migré. Une migration en attente ou une somme de contrôle
 * différente fait échouer le démarrage (code de sortie 1), sans toucher à {@code
 * flyway_schema_history}. Le démarrage HTTP normal garde la migration de Spring Boot.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(CommandFlywayStrategyConfig.CommandMode.class)
public class CommandFlywayStrategyConfig {

  /** Options de commande, comme {@code BoardCliRunner} et {@code BoardServiceApplication}. */
  private static final String VERIFY = "board.verify";

  private static final String DRAIN = "board.outbox-drain";

  /**
   * Valide le schéma au lieu de le migrer.
   *
   * @return la stratégie de validation seule
   */
  @Bean
  public FlywayMigrationStrategy validateOnlyMigrationStrategy() {
    return flyway -> {
      ValidateResult result = flyway.validateWithResult();
      if (!result.validationSuccessful) {
        int errors = result.invalidMigrations == null ? 0 : result.invalidMigrations.size();
        throw new IllegalStateException(
            "schéma board non à jour : validation Flyway refusée (migrations en écart : "
                + errors
                + ") ; la commande ne migre pas");
      }
    };
  }

  /** Vrai si la commande {@code verify} ou {@code outbox-drain} est demandée. */
  static final class CommandMode implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      Environment env = context.getEnvironment();
      return env.containsProperty(VERIFY) || env.containsProperty(DRAIN);
    }
  }
}
