package com.taskora.imports.domain.client;

/** Résultat typé d'un appel à Trello (I-ADR-4 point 5). */
public sealed interface TrelloResult {
  /**
   * Fichier copié dans le flux donné.
   *
   * @param bytes octets écrits
   */
  record Downloaded(long bytes) implements TrelloResult {}

  /**
   * Compte vérifié par {@code check}.
   *
   * @param account compte
   */
  record Checked(TrelloAccount account) implements TrelloResult {}

  /** 401 : jeton refusé (422 pour le navigateur). */
  record TokenRejected() implements TrelloResult {}

  /** 404. */
  record NotFound() implements TrelloResult {}

  /**
   * Autre statut.
   *
   * @param status code HTTP
   */
  record Refused(int status) implements TrelloResult {}

  /**
   * 429.
   *
   * @param seconds délai borné de 1 à 60 (défaut 10)
   */
  record RateLimited(int seconds) implements TrelloResult {}

  /** Plus de 100 Mio annoncés ou lus (EI5). */
  record TooLarge() implements TrelloResult {}

  /** Erreur réseau, redirection refusée, adresse non publique, URL hors liste. */
  record NetworkError() implements TrelloResult {}

  /** Échéance atteinte. */
  record Timeout() implements TrelloResult {}
}
