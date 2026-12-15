package com.taskora.notification.domain.push;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Politique de nouvel essai (N-ADR-6 point 4). */
public final class PushRetryPolicy {

  private static final List<Duration> BACKOFF =
      List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15));
  private static final long FIRST_TTL_SECONDS = 86_400;

  private PushRetryPolicy() {}

  /** Suite à donner à une livraison sur un abonnement. */
  public sealed interface Decision {}

  /** Rien à rejouer (succès, ou abonnement expiré à supprimer). */
  public record Completed() implements Decision {}

  /**
   * Nouvel essai.
   *
   * @param availableAt instant du prochain essai
   */
  public record Retry(Instant availableAt) implements Decision {}

  /** Échec définitif. */
  public record Abandoned() implements Decision {}

  /**
   * Décide de la suite.
   *
   * @param result résultat de l'envoi
   * @param retries nombre de nouveaux essais déjà faits (0 après le premier envoi)
   * @param now instant courant
   * @param expiresAt fin de validité (création + 24 h)
   * @return suite
   */
  public static Decision decide(PushResult result, int retries, Instant now, Instant expiresAt) {
    if (result instanceof PushResult.Delivered || result instanceof PushResult.Expired) {
      return new Completed();
    }
    if (!retryable(result) || retries >= BACKOFF.size()) {
      return new Abandoned();
    }
    Duration delay = BACKOFF.get(retries);
    Duration asked = retryAfter(result);
    Instant availableAt = now.plus(asked.compareTo(delay) > 0 ? asked : delay);
    return availableAt.isAfter(expiresAt) ? new Abandoned() : new Retry(availableAt);
  }

  /**
   * En-tête {@code TTL} : 86 400 au premier essai, puis le temps restant, au moins 1.
   *
   * @param retries nombre de nouveaux essais déjà faits
   * @param now instant courant
   * @param expiresAt fin de validité
   * @return secondes
   */
  public static long ttlSeconds(int retries, Instant now, Instant expiresAt) {
    if (retries == 0) {
      return FIRST_TTL_SECONDS;
    }
    return Math.max(1, Duration.between(now, expiresAt).toSeconds());
  }

  private static boolean retryable(PushResult result) {
    if (result instanceof PushResult.Refused refused) {
      return refused.status() == 429 || refused.status() >= 500;
    }
    return result instanceof PushResult.Failure failure && retryable(failure.kind());
  }

  private static boolean retryable(PushResult.FailureKind kind) {
    return switch (kind) {
      case TIMEOUT, CONNECT, IO, TLS -> true;
      case NOT_ALLOWED, BLOCKED_ADDRESS, INVALID_SUBSCRIPTION, NOT_CONFIGURED, PAYLOAD_TOO_LARGE ->
          false;
    };
  }

  /** {@code Retry-After}, pris en compte pour 429 et 503 seulement ; zéro sinon. */
  private static Duration retryAfter(PushResult result) {
    if (result instanceof PushResult.Refused refused
        && (refused.status() == 429 || refused.status() == 503)) {
      return refused.retryAfter().orElse(Duration.ZERO);
    }
    return Duration.ZERO;
  }
}
