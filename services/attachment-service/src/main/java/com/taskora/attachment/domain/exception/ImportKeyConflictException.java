package com.taskora.attachment.domain.exception;

import java.io.Serial;

/** Clé d'idempotence d'import déjà utilisée pour une autre cible (409). */
public final class ImportKeyConflictException extends AttachmentDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Crée le refus. */
  public ImportKeyConflictException() {
    super("Clé d'idempotence déjà utilisée pour un autre fichier.");
  }
}
