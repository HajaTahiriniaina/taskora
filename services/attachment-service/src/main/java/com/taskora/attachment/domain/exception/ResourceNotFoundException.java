package com.taskora.attachment.domain.exception;

import java.io.Serial;

/**
 * Ressource introuvable : inexistante, hors de portée du demandeur (non-membre), identifiant hors
 * de la règle E12, objet absent du stockage (DV-11). Même réponse dans tous les cas (404).
 */
public final class ResourceNotFoundException extends AttachmentDomainException {
  @Serial private static final long serialVersionUID = 1L;

  /** Message exact du contrat. */
  public static final String MESSAGE = "Ressource introuvable.";

  /** Crée l'exception. */
  public ResourceNotFoundException() {
    super(MESSAGE);
  }
}
