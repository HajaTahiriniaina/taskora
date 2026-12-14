package com.taskora.notification.domain.push;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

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
   * @param retryAfter délai demandé par une réponse 429 ou 503
   */
  record Refused(int status, Optional<Duration> retryAfter) implements PushResult {

    public Refused {
      Objects.requireNonNull(retryAfter, "retryAfter");
    }

    /**
     * Refus sans délai demandé.
     *
     * @param status code HTTP
     */
    public Refused(int status) {
      this(status, Optional.empty());
    }
  }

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
    INVALID_SUBSCRIPTION,
    /** Web Push sans clés VAPID. */
    NOT_CONFIGURED,
    /** Charge utile de plus de {@link PaddingRule#MAX_PAYLOAD_LENGTH} octets. */
    PAYLOAD_TOO_LARGE
  }
}
