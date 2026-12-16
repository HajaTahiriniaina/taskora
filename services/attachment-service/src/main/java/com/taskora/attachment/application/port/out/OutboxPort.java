package com.taskora.attachment.application.port.out;

/** Événements dans {@code attachment.outbox_message}, statut {@code HELD}. Squelette de T2. */
public interface OutboxPort {
  /**
   * Enregistre un événement.
   *
   * @param type {@code AttachmentAdded} ou {@code AttachmentRemoved}
   * @param aggregateId identifiant de la pièce jointe
   * @param cardId carte
   * @param actorId acteur
   */
  void hold(String type, int aggregateId, int cardId, long actorId);
}
