package com.taskora.identity.domain.model;

/** Issue d'une demande de renouvellement. */
public sealed interface Renewal {
  /** Session déjà finie (échue ou révoquée) : refus, rien à écrire. */
  record Refused() implements Renewal {}

  /**
   * Refus, et toute la session est à révoquer.
   *
   * @param reused vrai si un jeton déjà remplacé ou annulé a été présenté (copie probable)
   */
  record Revoked(boolean reused) implements Renewal {}

  /**
   * Jeton remplacé.
   *
   * @param session nouvel état à enregistrer
   */
  record Renewed(RefreshSession session) implements Renewal {}
}
