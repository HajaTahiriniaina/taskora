package com.taskora.board.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Tâches planifiées (relais de l'outbox, purge de la corbeille) du service seulement : une commande
 * ({@link CommandLineMode.Mode#COMMAND}) n'en lance aucune, même si elle dure (SC-TRASH-024).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Conditional(SchedulingConfig.NotCommand.class)
public class SchedulingConfig {

  /** Vrai hors du mode commande. */
  static final class NotCommand implements Condition {
    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
      return CommandLineMode.of(context.getEnvironment()) != CommandLineMode.Mode.COMMAND;
    }
  }
}
