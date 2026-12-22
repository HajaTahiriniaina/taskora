package com.taskora.imports.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Point d'entrée d'import-service (phase 6, I-ADR-1 à I-ADR-8). */
// Pas d'utilisateur en mémoire ni de mot de passe généré : aucune route authentifiée en T0.
@SpringBootApplication(
    scanBasePackages = "com.taskora.imports",
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class ImportServiceApplication {

  /**
   * Démarre le service.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    try {
      SpringApplication.run(ImportServiceApplication.class, args);
    } catch (RuntimeException e) {
      // Déjà rapporté par Spring Boot (analyseur d'échec) ; code de sortie non nul.
      System.exit(1);
    }
  }
}
