package com.taskora.notification.domain.model;

import java.util.Map;
import java.util.regex.Pattern;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Règles d'entrée de {@code PushController::subscribe} (SC-NOTIF-015, EN5, EN6, N-DV-6). */
public final class SubscriptionRules {

  private static final Pattern P256DH = Pattern.compile("[A-Za-z0-9_=-]{20,200}");
  private static final Pattern AUTH = Pattern.compile("[A-Za-z0-9_=-]{8,100}");
  private static final int DEVICE_LENGTH = 120;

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
    // U13 : un tableau JSON est refusé comme un scalaire.
    if (!(body instanceof Map<?, ?> data)) {
      return new Rejected("JSON invalide.");
    }
    String endpoint = text(data.get("endpoint"));
    if (!EndpointAllowlist.isAllowed(endpoint)) {
      return new Rejected("Service de notification du navigateur non reconnu.");
    }
    Object keys = data.get("keys");
    String p256dh = keys instanceof Map<?, ?> map ? text(map.get("p256dh")) : "";
    String auth = keys instanceof Map<?, ?> map ? text(map.get("auth")) : "";
    if (!P256DH.matcher(p256dh).matches() || !AUTH.matcher(auth).matches()) {
      return new Rejected("Clés de notification invalides.");
    }
    return new Accepted(endpoint, p256dh, auth, device(data.get("device")));
  }

  /**
   * Endpoint d'un désabonnement ou d'un test ; chaîne vide s'il est absent ou n'est pas une chaîne.
   *
   * @param body objet JSON décodé
   * @return endpoint
   */
  public static String endpointOf(Map<String, ?> body) {
    return text(body.get("endpoint"));
  }

  /** EN5 : une valeur non chaîne vaut une valeur absente. */
  private static String text(@Nullable Object value) {
    return value instanceof String text ? text : "";
  }

  /** {@code mb_substr(trim($device), 0, 120) ?: null} ; non chaîne : nul (N-DV-6). */
  private static @Nullable String device(@Nullable Object value) {
    String device = PhpString.prefix(PhpString.trim(text(value)), DEVICE_LENGTH);
    return device.isEmpty() || "0".equals(device) ? null : device;
  }
}
