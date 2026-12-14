package com.taskora.attachment.domain.exception;

import java.io.Serial;

/** Refus métier d'attachment-service : le message est celui du corps JSON d'erreur (A4). */
public abstract class AttachmentDomainException extends RuntimeException {
  @Serial private static final long serialVersionUID = 1L;

  /**
   * Crée l'exception.
   *
   * @param message message exact du contrat (corps {@code {"error":…}})
   */
  protected AttachmentDomainException(String message) {
    super(message);
  }
}
