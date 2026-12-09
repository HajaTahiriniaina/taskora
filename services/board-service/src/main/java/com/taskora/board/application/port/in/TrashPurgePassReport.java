package com.taskora.board.application.port.in;

import java.time.Duration;

/**
 * Rapport d'une passe de purge planifiée : nombres seulement, jamais de clé, de nom ni de titre.
 *
 * @param outcome issue
 * @param reason pour {@code SKIPPED} : {@code disabled}, {@code switch-off}, {@code
 *     switch-unreadable}, {@code instance-lock} ou {@code global-lock} ; sinon {@code ""}
 * @param boards tableaux purgés
 * @param lists listes purgées (hors celles emportées par un tableau purgé)
 * @param cards cartes purgées (hors celles emportées par un conteneur purgé)
 * @param keys clés de stockage publiées
 * @param messages messages {@code StorageKeysReleased} écrits
 * @param failedItems éléments en échec après reprises
 * @param interrupted vrai si la passe s'est arrêtée avant la fin (interrupteur ou verrou perdu)
 * @param duration durée
 */
public record TrashPurgePassReport(
    Outcome outcome,
    String reason,
    int boards,
    int lists,
    int cards,
    int keys,
    int messages,
    int failedItems,
    boolean interrupted,
    Duration duration) {

  /** Issue d'une passe. */
  public enum Outcome {
    /** Passe jouée. */
    EXECUTED,
    /** Passe sautée (voir {@code reason}). */
    SKIPPED,
    /** Passe interrompue par une erreur. */
    FAILED
  }
}
