package com.taskora.imports.config;

import java.util.function.Function;

/** Valide l'environnement avant toute connexion (I-ADR-6, SC-IMPORT-034). */
public final class ConfigurationGuard {
  private ConfigurationGuard() {}

  /**
   * Lit et valide les variables.
   *
   * @param env lecture d'une variable d'environnement (nul si absente)
   * @return configuration
   * @throws ConfigurationException refus, message sans valeur
   */
  public static ImportProperties validate(Function<String, String> env) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
