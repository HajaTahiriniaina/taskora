package com.taskora.attachment.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Refus de configuration (A-ATT-7) affiché sans trace : le message exact, qui ne contient aucune
 * valeur, et l'action attendue.
 */
public class ConfigurationFailureAnalyzer extends AbstractFailureAnalyzer<ConfigurationException> {

  @Override
  protected FailureAnalysis analyze(Throwable rootFailure, ConfigurationException cause) {
    return new FailureAnalysis(
        String.valueOf(cause.getMessage()),
        "Corriger les variables d'environnement d'attachment-service (A-ATT-7).",
        cause);
  }
}
