package com.taskora.notification.config;

import java.io.Serial;

/** Configuration refusée au démarrage (N-ADR-7) : message explicite, sans aucune valeur. */
public class ConfigurationException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param message message exact de N-ADR-7
   */
  public ConfigurationException(String message) {
    super(message);
  }
}
