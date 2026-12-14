package com.taskora.notification.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Point d'entrée de notification-service (phase 5, N-ADR-1 à N-ADR-8). */
// Pas d'utilisateur en mémoire ni de mot de passe généré : aucune route authentifiée en T0.
@SpringBootApplication(
    scanBasePackages = "com.taskora.notification",
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class NotificationServiceApplication {

  /**
   * Démarre le service.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    try {
      SpringApplication.run(NotificationServiceApplication.class, args);
    } catch (RuntimeException e) {
      // Déjà rapporté par Spring Boot (analyseur d'échec) ; code de sortie non nul.
      System.exit(1);
    }
  }
}
