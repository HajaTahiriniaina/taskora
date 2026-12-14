package com.taskora.notification.config;

import java.nio.file.Path;
import java.time.ZoneId;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Configuration validée par {@link ConfigurationGuard} (N-ADR-7). {@code toString()} sans aucune
 * valeur.
 *
 * @param dbUrl {@code NOTIFICATION_DB_URL}
 * @param dbUser {@code NOTIFICATION_DB_USER}
 * @param dbPassword {@code NOTIFICATION_DB_PASSWORD}
 * @param legacyZone {@code LEGACY_ZONE}
 * @param vapidPublicKey {@code VAPID_PUBLIC_KEY}, chaîne telle que configurée, nul si non configuré
 * @param vapidPrivateKey {@code VAPID_PRIVATE_KEY}, nul si non configuré
 * @param vapidSubject {@code VAPID_SUBJECT}, ou {@code mailto:admin@example.com}
 * @param internalSecret {@code INTERNAL_SECRET_BOARD_TO_NOTIFICATION}
 * @param jwtPublicKeyPath {@code JWT_PUBLIC_KEY_PATH}
 * @param routingMarker {@code NOTIFICATION_ROUTING_MARKER=on}
 */
public record NotificationProperties(
    String dbUrl,
    String dbUser,
    String dbPassword,
    ZoneId legacyZone,
    @Nullable String vapidPublicKey,
    @Nullable String vapidPrivateKey,
    String vapidSubject,
    String internalSecret,
    Path jwtPublicKeyPath,
    boolean routingMarker) {

  /**
   * Les deux clés VAPID sont présentes ({@code PushSender::isConfigured}).
   *
   * @return vrai si le Web Push est configuré
   */
  public boolean pushConfigured() {
    throw new UnsupportedOperationException("BackCodeur");
  }

  @Override
  public String toString() {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
