package com.taskora.notification.config;

import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Point d'entrée de notification-service (squelette de T0, à implémenter par BackCodeur). */
@SpringBootApplication(scanBasePackages = "com.taskora.notification")
public class NotificationServiceApplication {

  /**
   * Démarre le service.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
