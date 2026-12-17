package com.taskora.imports.config;

/** Configuration invalide : message sans valeur secrète. */
public class ConfigurationException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param message message exact (I-ADR-6)
   */
  public ConfigurationException(String message) {
    super(message);
  }
}
