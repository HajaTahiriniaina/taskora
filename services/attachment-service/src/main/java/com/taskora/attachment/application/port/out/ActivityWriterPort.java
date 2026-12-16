package com.taskora.attachment.application.port.out;

import java.time.LocalDateTime;

/** Historique : {@code INSERT} dans {@code taskora.activity} (D-ATT-3 = a). Squelette de T2. */
public interface ActivityWriterPort {
  /**
   * Insère une activité.
   *
   * @param cardId carte
   * @param actorId acteur
   * @param type {@code attachment} ou {@code attachment_removed}
   * @param dataJson données déjà encodées
   * @param createdAt heure murale de Paris
   */
  void insert(int cardId, long actorId, String type, String dataJson, LocalDateTime createdAt);
}
