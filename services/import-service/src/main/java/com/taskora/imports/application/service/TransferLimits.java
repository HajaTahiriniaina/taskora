package com.taskora.imports.application.service;

import java.time.Duration;

/**
 * Durées et nombre maximal de fichiers d'une passe (ordre de travail T2 §3.2 et §5), injectés par
 * le constructeur et jamais par une propriété d'exploitation (I-ADR-14 point 1).
 *
 * @param startBudget délai au-delà duquel la passe ne démarre plus de fichier
 * @param passDeadline échéance des téléchargements de la passe
 * @param slowStartWindow un fichier commencé avant ce délai compte son échéance (Q-T2-1)
 * @param attachmentTimeout délai propre de l'envoi à attachment-service
 * @param maxFilesPerPass fichiers traités au plus par passe
 */
public record TransferLimits(
    Duration startBudget,
    Duration passDeadline,
    Duration slowStartWindow,
    Duration attachmentTimeout,
    int maxFilesPerPass) {

  /**
   * Valeurs de production.
   *
   * @return 40 s, 45 s, 5 s, 60 s et 500
   */
  public static TransferLimits defaults() {
    return new TransferLimits(
        Duration.ofSeconds(40),
        Duration.ofSeconds(45),
        Duration.ofSeconds(5),
        Duration.ofSeconds(60),
        500);
  }
}
