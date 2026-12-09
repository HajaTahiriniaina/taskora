package com.taskora.attachment.application.port.out;

import java.io.Serial;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Toute erreur du stockage autre que « absent » (A-ATT-2 point 2). Le message ne contient ni clé,
 * ni URL, ni identifiant, ni nom de bucket : une opération, un nombre de clés et un code.
 */
public class StorageUnavailableException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  private final String operation;
  private final int keyCount;
  private final String errorCode;

  /**
   * Crée l'exception.
   *
   * @param operation opération du port ({@code put}, {@code info}, {@code deleteMany}…)
   * @param keyCount nombre de clés concernées
   * @param errorCode code d'erreur du stockage (sans donnée)
   * @param cause cause (jamais journalisée telle quelle par le service)
   */
  public StorageUnavailableException(
      String operation, int keyCount, String errorCode, @Nullable Throwable cause) {
    super(
        "Stockage indisponible : "
            + operation
            + ", "
            + keyCount
            + " clé(s), code "
            + errorCode
            + ".",
        cause);
    this.operation = operation;
    this.keyCount = keyCount;
    this.errorCode = errorCode;
  }

  /**
   * Opération.
   *
   * @return opération du port
   */
  public String operation() {
    return operation;
  }

  /**
   * Nombre de clés.
   *
   * @return nombre de clés concernées
   */
  public int keyCount() {
    return keyCount;
  }

  /**
   * Code d'erreur.
   *
   * @return code d'erreur du stockage
   */
  public String errorCode() {
    return errorCode;
  }
}
