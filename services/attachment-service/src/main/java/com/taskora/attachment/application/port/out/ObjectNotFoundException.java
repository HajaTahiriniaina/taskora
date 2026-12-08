package com.taskora.attachment.application.port.out;

/** Objet absent du stockage ({@code download}, {@code openStream}, {@code deliveryFor} local). */
public class ObjectNotFoundException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Crée l'exception (message sans clé). */
  public ObjectNotFoundException() {
    super("Objet introuvable.");
  }
}
