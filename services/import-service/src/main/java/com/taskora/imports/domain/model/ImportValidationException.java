package com.taskora.imports.domain.model;

import java.io.Serial;

/** Entrée refusée (HTTP 400) : le message est exact, sans valeur secrète. */
public class ImportValidationException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message d'IF4 et d'EI2 : ce qui n'a pas la forme d'un export Trello. */
  public static final String NOT_AN_EXPORT =
      "Ce fichier n'est pas un export JSON de tableau Trello.";

  /**
   * Crée l'exception.
   *
   * @param message message exact de la spec
   */
  public ImportValidationException(String message) {
    super(message);
  }

  /**
   * Refus d'un export mal formé.
   *
   * @return exception portant {@link #NOT_AN_EXPORT}
   */
  public static ImportValidationException notAnExport() {
    return new ImportValidationException(NOT_AN_EXPORT);
  }
}
