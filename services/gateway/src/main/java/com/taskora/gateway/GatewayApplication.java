package com.taskora.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Point d'entrée unique de {@code /api/**} (phase 7, G-ADR-1). */
@SpringBootApplication
public class GatewayApplication {

  /**
   * Démarre la gateway.
   *
   * @param args arguments de la ligne de commande
   */
  public static void main(String[] args) {
    SpringApplication.run(GatewayApplication.class, args);
  }
}
