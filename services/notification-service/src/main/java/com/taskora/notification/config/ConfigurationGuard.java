package com.taskora.notification.config;

import com.taskora.notification.adapter.out.push.VapidKeys;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Validation de la configuration avant toute connexion (N-ADR-7, SC-NOTIF-016). */
public final class ConfigurationGuard {

  /** Secrets d'autres services (U12) : leur présence est un refus. */
  private static final List<String> FORBIDDEN =
      List.of(
          "INTERNAL_API_SECRET",
          "INTERNAL_SECRET_BOARD_TO_SYMFONY",
          "INTERNAL_SECRET_IDENTITY_TO_BOARD",
          "INTERNAL_SECRET_BOARD_TO_ATTACHMENT",
          "JWT_PASSPHRASE",
          "JWT_SECRET_KEY",
          "AWS_SECRET_ACCESS_KEY");

  private static final int MIN_INTERNAL_SECRET_LENGTH = 32;
  private static final String DEFAULT_SUBJECT = "mailto:admin@example.com";

  private ConfigurationGuard() {}

  /**
   * Valide la configuration.
   *
   * @param variables valeur d'une variable par son nom, ou nul si absente
   * @return configuration validée
   * @throws ConfigurationException refus, message exact de N-ADR-7, sans valeur
   */
  public static NotificationProperties validate(Function<String, @Nullable String> variables) {
    for (String name : FORBIDDEN) {
      if (!raw(variables, name).isEmpty()) {
        throw new ConfigurationException(name + " ne doit pas être fourni à notification-service.");
      }
    }

    String dbPassword = raw(variables, "NOTIFICATION_DB_PASSWORD");
    if (dbPassword.isEmpty()) {
      throw new ConfigurationException("NOTIFICATION_DB_PASSWORD est obligatoire.");
    }

    String publicKey = raw(variables, "VAPID_PUBLIC_KEY");
    String privateKey = raw(variables, "VAPID_PRIVATE_KEY");
    String internalSecret = raw(variables, "INTERNAL_SECRET_BOARD_TO_NOTIFICATION");
    if (internalSecret.length() < MIN_INTERNAL_SECRET_LENGTH
        || internalSecret.equals(dbPassword)
        || internalSecret.equals(privateKey)) {
      throw new ConfigurationException(
          "INTERNAL_SECRET_BOARD_TO_NOTIFICATION est vide, trop court ou réutilisé.");
    }

    checkVapidKeys(publicKey, privateKey);

    return new NotificationProperties(
        orDefault(variables, "NOTIFICATION_DB_URL", "jdbc:mariadb://database:3306/taskora"),
        orDefault(variables, "NOTIFICATION_DB_USER", "notification"),
        dbPassword,
        zone(orDefault(variables, "LEGACY_ZONE", "Europe/Paris")),
        publicKey.isEmpty() ? null : publicKey,
        privateKey.isEmpty() ? null : privateKey,
        subject(orDefault(variables, "VAPID_SUBJECT", DEFAULT_SUBJECT)),
        internalSecret,
        Path.of(orDefault(variables, "JWT_PUBLIC_KEY_PATH", "/run/taskora/jwt/public.pem")),
        "on".equals(raw(variables, "NOTIFICATION_ROUTING_MARKER")));
  }

  /** Deux clés vides : Web Push non configuré (parité) ; sinon paire complète et cohérente. */
  private static void checkVapidKeys(String publicKey, String privateKey) {
    if (publicKey.isEmpty() && privateKey.isEmpty()) {
      return;
    }
    if (publicKey.isEmpty() || privateKey.isEmpty()) {
      throw new ConfigurationException(
          "VAPID_PUBLIC_KEY et VAPID_PRIVATE_KEY doivent être fournies ensemble.");
    }
    try {
      VapidKeys.of(publicKey, privateKey);
    } catch (IllegalArgumentException e) {
      throw new ConfigurationException(String.valueOf(e.getMessage()));
    }
  }

  /** ASCII imprimable, {@code mailto:} non vide ou URL {@code https://} avec hôte (N-DV-5). */
  private static String subject(String value) {
    boolean printable = value.chars().allMatch(c -> c >= 0x20 && c <= 0x7e);
    boolean mail = value.startsWith("mailto:") && value.length() > "mailto:".length();
    if (printable && (mail || isHttpsUrl(value))) {
      return value;
    }
    throw new ConfigurationException("VAPID_SUBJECT doit commencer par mailto: ou https://.");
  }

  private static boolean isHttpsUrl(String value) {
    if (!value.startsWith("https://")) {
      return false;
    }
    try {
      String host = new URI(value).getHost();
      return host != null && !host.isEmpty();
    } catch (URISyntaxException e) {
      return false;
    }
  }

  private static ZoneId zone(String value) {
    try {
      return ZoneId.of(value);
    } catch (DateTimeException e) {
      throw new ConfigurationException("LEGACY_ZONE doit être un fuseau horaire valide.");
    }
  }

  private static String raw(Function<String, @Nullable String> variables, String name) {
    String value = variables.apply(name);
    return value == null ? "" : value;
  }

  private static String orDefault(
      Function<String, @Nullable String> variables, String name, String fallback) {
    String value = raw(variables, name);
    return value.isEmpty() ? fallback : value;
  }
}
