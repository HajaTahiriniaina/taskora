package com.taskora.notification.domain.push;

/** Résultat d'un envoi (N-ADR-3 point 1). */
public sealed interface PushResult {

  /** 2xx. */
  record Delivered() implements PushResult {}

  /**
   * 404 ou 410 : abonnement à supprimer.
   *
   * @param status code HTTP
   */
  record Expired(int status) implements PushResult {}

  /**
   * Toute autre réponse de code 300 ou plus.
   *
   * @param status code HTTP
   */
  record Refused(int status) implements PushResult {}

  /**
   * Aucun code HTTP.
   *
   * @param kind cause
   */
  record Failure(FailureKind kind) implements PushResult {}

  /** Cause d'une panne. */
  enum FailureKind {
    TIMEOUT,
    CONNECT,
    IO,
    TLS,
    NOT_ALLOWED,
    BLOCKED_ADDRESS,
    INVALID_SUBSCRIPTION
  }
}
