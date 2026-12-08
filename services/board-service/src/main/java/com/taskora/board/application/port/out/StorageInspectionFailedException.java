package com.taskora.board.application.port.out;

import java.io.Serial;

/**
 * Inspection du stockage impossible : réseau, délai, statut autre que 200, corps non conforme à
 * {@code symfony.internal.yaml#inspectStorageObjects}. Le message ne contient aucune clé.
 */
public class StorageInspectionFailedException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param cause cause technique, sans donnée
   */
  public StorageInspectionFailedException(String cause) {
    super(cause);
  }
}
