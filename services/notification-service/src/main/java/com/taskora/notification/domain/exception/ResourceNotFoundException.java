package com.taskora.notification.domain.exception;

/**
 * Notification inexistante, d'un autre compte ou identifiant non canonique : un seul 404 (EN2,
 * EN4).
 */
public final class ResourceNotFoundException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Crée l'exception (message fixe du contrat, aucune donnée). */
  public ResourceNotFoundException() {
    super("Ressource introuvable.");
  }
}
