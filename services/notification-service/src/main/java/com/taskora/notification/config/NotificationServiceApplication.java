package com.taskora.notification.config;

import com.taskora.notification.adapter.in.cli.VapidFingerprintCommandRunner;
import com.taskora.notification.adapter.in.cli.VerifyCommandRunner;
import com.taskora.notification.application.port.in.VerifyNotificationInvariantsUseCase;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurationExcludeFilter;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

/** Point d'entrée de notification-service (phase 5, N-ADR-1 à N-ADR-8). */
// Pas d'utilisateur en mémoire ni de mot de passe généré : l'authentification est le JWT seul.
@SpringBootApplication(
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
@ComponentScan(
    basePackages = "com.taskora.notification",
    excludeFilters = {
      @ComponentScan.Filter(type = FilterType.CUSTOM, classes = TypeExcludeFilter.class),
      @ComponentScan.Filter(
          type = FilterType.CUSTOM,
          classes = AutoConfigurationExcludeFilter.class),
      @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = VerifyContext.class)
    })
public class NotificationServiceApplication {

  /**
   * Démarre le service.
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    if (VapidFingerprintCommandRunner.requested(args)) {
      System.exit(fingerprint());
    }
    if (VerifyCommandRunner.requested(args)) {
      System.exit(verify(args));
    }
    try {
      SpringApplication.run(NotificationServiceApplication.class, args);
    } catch (RuntimeException e) {
      // Déjà rapporté par Spring Boot (analyseur d'échec) ; code de sortie non nul.
      System.exit(1);
    }
  }

  /**
   * Empreinte VAPID ({@code --notification.vapid-fingerprint}) : configuration validée par {@link
   * ConfigurationGuard}, sans contexte Spring, sans base ni client Web Push (N-ADR-12 point 7).
   *
   * @return code de sortie (0 ou 1)
   */
  static int fingerprint() {
    return VapidFingerprintCommandRunner.run(
        () -> {
          try {
            NotificationProperties properties =
                ConfigurationGuard.validate(NotificationServiceApplication::variable);
            return new VapidFingerprintCommandRunner.Settings(
                properties.pushConfigured(), properties.vapidPublicKey());
          } catch (ConfigurationException e) {
            throw new VapidFingerprintCommandRunner.Refused(String.valueOf(e.getMessage()));
          }
        },
        System.out,
        System.err);
  }

  private static @Nullable String variable(String name) {
    String value = System.getenv(name);
    return value != null ? value : System.getProperty(name);
  }

  /**
   * Compteurs d'invariants ({@code --notification.verify}) dans un contexte minimal : base en
   * lecture seule, sans serveur web, sans client Web Push, sans migration (N-ADR-11 point 4).
   *
   * @param args arguments
   * @return code de sortie (0, 1 ou 2)
   */
  static int verify(String... args) {
    VerifyCommandRunner.Request request = VerifyCommandRunner.parse(args);
    if (request == null) {
      IO.println("notification.verify : mode ou fichier d'état invalide");
      return 1;
    }
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(VerifyContext.class)
            .web(WebApplicationType.NONE)
            .logStartupInfo(false)
            // Ces journaux peuvent porter l'adresse JDBC : la sortie de la commande n'en a aucune.
            .properties(
                "logging.level.org.flywaydb=OFF",
                "logging.level.com.zaxxer.hikari=OFF",
                "logging.level.org.mariadb=OFF",
                "logging.level.org.springframework=OFF")
            .run(args)) {
      context.getBean("schemaValidation", Runnable.class).run();
      return new VerifyCommandRunner(
              context.getBean(VerifyNotificationInvariantsUseCase.class), System.out)
          .run(request);
    } catch (RuntimeException e) {
      // Configuration, base ou schéma refusés : erreur technique, sans valeur dans la sortie.
      IO.println("notification.verify : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }
}
