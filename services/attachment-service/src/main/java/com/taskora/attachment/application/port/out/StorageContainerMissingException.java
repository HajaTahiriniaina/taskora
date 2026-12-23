package com.taskora.attachment.application.port.out;

import java.io.Serial;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Le contenant des objets (compartiment S3, racine locale) est absent : une erreur du stockage,
 * jamais « objet absent ». Type distinct pour l'appelant qui doit garder son « introuvable »
 * ({@code HEAD /content}).
 */
public class StorageContainerMissingException extends StorageUnavailableException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception, pour une clé.
   *
   * @param operation opération du port
   * @param errorCode code d'erreur du stockage (sans donnée)
   * @param cause cause
   */
  public StorageContainerMissingException(
      String operation, String errorCode, @Nullable Throwable cause) {
    super(operation, 1, errorCode, cause);
  }
}
