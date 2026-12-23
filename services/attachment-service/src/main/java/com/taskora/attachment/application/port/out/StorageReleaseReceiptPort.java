package com.taskora.attachment.application.port.out;

/** Reçus de {@code release} dans {@code attachment.internal_event_receipt} (T4). Squelette. */
public interface StorageReleaseReceiptPort {
  /**
   * Indique si l’événement a déjà été traité.
   *
   * @param eventId UUID en minuscules
   * @return vrai si le reçu existe
   */
  boolean isRecorded(String eventId);

  /**
   * Écrit le reçu (horodaté en UTC), après la suppression réussie.
   *
   * @param eventId UUID en minuscules
   * @return faux si une autre livraison l'avait déjà écrit (ce n'est pas une erreur)
   */
  boolean insertIfAbsent(String eventId);
}
