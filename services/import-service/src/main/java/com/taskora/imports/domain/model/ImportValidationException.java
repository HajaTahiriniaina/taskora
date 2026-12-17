package com.taskora.imports.domain.model;

/** Entrée refusée (HTTP 400) : le message est exact, sans valeur secrète. */
public class ImportValidationException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param message message exact de la spec
   */
  public ImportValidationException(String message) {
    super(message);
  }
}
