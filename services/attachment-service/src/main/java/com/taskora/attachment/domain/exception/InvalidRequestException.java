package com.taskora.attachment.domain.exception;

import java.io.Serial;

/** Corps de requête refusé (400), avec le message exact du contrat. */
public final class InvalidRequestException extends AttachmentDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Fichier absent, invalide ou au-delà de la limite (AF16). */
  public static final String MISSING_FILE = "Fichier manquant ou trop volumineux (100 Mo max).";

  /** Corps JSON indécodable ou scalaire. */
  public static final String INVALID_JSON = "JSON invalide.";

  /**
   * Crée le refus.
   *
   * @param message message exact du contrat
   */
  public InvalidRequestException(String message) {
    super(message);
  }
}
