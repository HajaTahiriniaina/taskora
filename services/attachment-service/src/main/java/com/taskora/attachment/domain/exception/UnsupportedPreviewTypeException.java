package com.taskora.attachment.domain.exception;

import java.io.Serial;

/** Type de fichier sans aperçu PDF (422). */
public final class UnsupportedPreviewTypeException extends AttachmentDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message exact du contrat. */
  public static final String MESSAGE = "Aucun aperçu PDF pour ce type de fichier.";

  /** Crée l'exception. */
  public UnsupportedPreviewTypeException() {
    super(MESSAGE);
  }
}
