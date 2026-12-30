package com.taskora.board.config;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Destinataire des notifications de l'outbox (T3, N-ADR-13 point 11) : {@code
 * board.notification.internal-url} ← {@code NOTIFICATION_INTERNAL_URL} et {@code
 * board.notification.secret} ← {@code INTERNAL_SECRET_BOARD_TO_NOTIFICATION}.
 *
 * <p>Les deux sont obligatoires, sans repli. Les messages de refus nomment la variable, jamais sa
 * valeur.
 *
 * @param internalUrl adresse fixe ({@code http://web:8088}), vide par défaut
 * @param secret secret envoyé à cette adresse, vide par défaut ; jamais dans {@link #toString()}
 */
@ConfigurationProperties("board.notification")
public record NotificationEndpointProperties(
    @Nullable String internalUrl, @Nullable String secret) {

  private static final String URL_VARIABLE = "NOTIFICATION_INTERNAL_URL";
  private static final String SECRET_VARIABLE = "INTERNAL_SECRET_BOARD_TO_NOTIFICATION";
  private static final int MIN_SECRET_LENGTH = 32;

  /**
   * Adresse et secret à utiliser pour livrer les notifications.
   *
   * @param url URL de base
   * @param secret valeur de {@code X-Internal-Secret}
   */
  record Target(String url, String secret) {
    @Override
    public String toString() {
      return "Target[secret masqué]";
    }
  }

  /**
   * Destinataire des appels ; refuse de démarrer sur une variable absente ou un secret faible ou
   * réutilisé.
   */
  Target target(BoardProperties properties) {
    String url = internalUrl == null ? "" : internalUrl;
    String value = secret == null ? "" : secret;
    if (url.isBlank()) {
      throw new IllegalStateException(URL_VARIABLE + " doit être défini et non vide.");
    }
    if (value.isBlank()) {
      throw new IllegalStateException(SECRET_VARIABLE + " doit être défini et non vide.");
    }
    if (value.length() < MIN_SECRET_LENGTH) {
      throw new IllegalStateException(
          SECRET_VARIABLE + " doit compter au moins " + MIN_SECRET_LENGTH + " caractères.");
    }
    if (value.equals(properties.internal().identityToBoardSecret())) {
      throw new IllegalStateException(
          SECRET_VARIABLE
              + " doit être différent de "
              + BoardProperties.IDENTITY_TO_BOARD
              + " (U12).");
    }
    return new Target(url, value);
  }

  @Override
  public String toString() {
    return "NotificationEndpointProperties[secret masqué]";
  }
}
