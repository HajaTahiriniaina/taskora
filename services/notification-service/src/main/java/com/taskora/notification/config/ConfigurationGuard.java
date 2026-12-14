package com.taskora.notification.config;

import java.util.function.Function;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Validation de la configuration avant toute connexion (N-ADR-7, SC-NOTIF-016). */
public final class ConfigurationGuard {

  private ConfigurationGuard() {}

  /**
   * Valide la configuration.
   *
   * @param variables valeur d'une variable par son nom, ou nul si absente
   * @return configuration validée
   * @throws ConfigurationException refus, message exact de N-ADR-7, sans valeur
   */
  public static NotificationProperties validate(Function<String, @Nullable String> variables) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
