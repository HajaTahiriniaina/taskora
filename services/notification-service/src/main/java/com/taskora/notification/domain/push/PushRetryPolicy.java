package com.taskora.notification.domain.push;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** Politique de nouvel essai (N-ADR-6 point 4). */
public final class PushRetryPolicy {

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
   * @param retryAfter délai demandé par une réponse 429
   * @return suite
   */
  public static Decision decide(
      PushResult result,
      int retries,
      Instant now,
      Instant expiresAt,
      Optional<Duration> retryAfter) {
    throw new UnsupportedOperationException("BackCodeur");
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
    throw new UnsupportedOperationException("BackCodeur");
  }
}
