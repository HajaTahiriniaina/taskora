package com.taskora.attachment.config;

import java.io.Serial;

/** Configuration refusée au démarrage (A-ATT-7) : message explicite, sans aucune valeur. */
public class ConfigurationException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param message message exact d'A-ATT-7
   */
  public ConfigurationException(String message) {
    super(message);
  }
}
