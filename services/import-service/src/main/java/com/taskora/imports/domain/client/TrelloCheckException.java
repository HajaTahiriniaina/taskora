package com.taskora.imports.domain.client;

import java.io.Serial;

/** Échec de {@code check} à rendre tel quel au navigateur (422 ou 502, EI7). */
public class TrelloCheckException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;
  private final int status;

  /**
   * Crée l'exception.
   *
   * @param status code HTTP
   * @param message message exact
   */
  public TrelloCheckException(int status, String message) {
    super(message);
    this.status = status;
  }

  /**
   * Code HTTP.
   *
   * @return code
   */
  public int status() {
    return status;
  }
}
