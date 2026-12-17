package com.taskora.imports.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Point d'entrée d'import-service (phase 6, I-ADR-1 à I-ADR-8). Squelette. */
@SpringBootApplication(scanBasePackages = "com.taskora.imports")
public class ImportServiceApplication {
  /**
   * Démarre le service.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    SpringApplication.run(ImportServiceApplication.class, args);
  }
}
