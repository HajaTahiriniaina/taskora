package com.taskora.imports.application.service;

import java.time.Duration;

/**
 * Durée d'un « laisser sur Trello » (ordre de travail T2 §3.6 point 6), injectée par le
 * constructeur et jamais par une propriété d'exploitation. Aucune page n'est commencée après
 * l'échéance, et aucun appel à board-service ne la dépasse.
 *
 * @param deadline échéance de la requête
 */
public record AbandonLimits(Duration deadline) {

  /**
   * Valeurs de production.
   *
   * @return 45 s
   */
  public static AbandonLimits defaults() {
    return new AbandonLimits(Duration.ofSeconds(45));
  }
}
