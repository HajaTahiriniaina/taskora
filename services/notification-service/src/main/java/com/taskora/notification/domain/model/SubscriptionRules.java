package com.taskora.notification.domain.model;

import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Règles d'entrée de {@code PushController::subscribe} (SC-NOTIF-015, EN5, EN6, N-DV-6). */
public final class SubscriptionRules {

  private SubscriptionRules() {}

  /** Résultat du contrôle d'un corps. */
  public sealed interface Outcome {}

  /**
   * Corps accepté.
   *
   * @param endpoint endpoint
   * @param p256dh clé
   * @param auth secret
   * @param device libellé rogné et coupé, ou nul
   */
  public record Accepted(String endpoint, String p256dh, String auth, @Nullable String device)
      implements Outcome {}

  /**
   * Corps refusé (400).
   *
   * @param message message exact
   */
  public record Rejected(String message) implements Outcome {}

  /**
   * Contrôle le corps de {@code POST /api/push/subscriptions}.
   *
   * @param body corps JSON décodé ({@code Map}, {@code List}, chaîne, nombre, booléen ou nul) ; un
   *     corps vide est une table vide ; un JSON mal formé est refusé avant l'appel
   * @return résultat
   */
  public static Outcome subscribe(@Nullable Object body) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Endpoint d'un désabonnement ou d'un test ; chaîne vide s'il est absent ou n'est pas une chaîne.
   *
   * @param body objet JSON décodé
   * @return endpoint
   */
  public static String endpointOf(Map<String, ?> body) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
