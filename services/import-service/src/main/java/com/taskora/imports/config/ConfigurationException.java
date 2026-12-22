package com.taskora.imports.config;

import java.io.Serial;

/** Configuration invalide : message sans valeur secrète. */
public class ConfigurationException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param message message exact (I-ADR-6)
   */
  public ConfigurationException(String message) {
    super(message);
  }
}
