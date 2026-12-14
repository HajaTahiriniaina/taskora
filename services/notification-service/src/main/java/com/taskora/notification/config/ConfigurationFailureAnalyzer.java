package com.taskora.notification.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Refus de configuration (N-ADR-7) affiché sans trace : le message exact, qui ne contient aucune
 * valeur, et l'action attendue.
 */
public class ConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<ConfigurationException> {

  @Override
  protected FailureAnalysis analyze(Throwable rootFailure, ConfigurationException cause) {
    return new FailureAnalysis(
        String.valueOf(cause.getMessage()),
        "Corriger les variables d'environnement de notification-service (N-ADR-7).",
        cause);
  }
}
