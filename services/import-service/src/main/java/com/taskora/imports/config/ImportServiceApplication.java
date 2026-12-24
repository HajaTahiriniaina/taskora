package com.taskora.imports.config;

import com.taskora.imports.adapter.in.cli.VerifyCommandRunner;
import com.taskora.imports.application.port.in.VerifyImportInvariantsUseCase;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.security.Security;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** Point d'entrée d'import-service (phase 6, I-ADR-1 à I-ADR-8). */
// Pas d'utilisateur en mémoire ni de mot de passe généré : aucune route authentifiée en T0.
@SpringBootApplication(
    scanBasePackages = "com.taskora.imports",
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class ImportServiceApplication {

  /**
   * Démarre le service ; avec {@code --import.trello} ou {@code --import.verify}, exécute la
   * commande sans serveur web ni migration et sort avec son code (I-ADR-13).
   *
   * @param args arguments
   */
  public static void main(String[] args) {
    // D-DNS : un service appelé arrêté ou recréé doit être rejoint vite ; la JVM garderait sinon
    // l'échec de
    // résolution 10 s et l'ancienne adresse 30 s. Lu à la première résolution seulement.
    Security.setProperty("networkaddress.cache.negative.ttl", "0");
    Security.setProperty("networkaddress.cache.ttl", "5");
    PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    switch (CommandLineMode.of(args)) {
      case CommandLineMode.Serve() -> serve(args);
      case CommandLineMode.Import(String file, String owner) ->
          System.exit(importTrello(file, owner, out, args));
      case CommandLineMode.Verify(boolean baseline, String file) ->
          System.exit(verify(baseline, file, out, args));
      case CommandLineMode.Refused(String option) -> {
        out.println("Ligne de commande refusée : " + option);
        System.exit(1);
      }
    }
  }

  private static void serve(String[] args) {
    try {
      SpringApplication.run(ImportServiceApplication.class, args);
    } catch (RuntimeException e) {
      // Déjà rapporté par Spring Boot (analyseur d'échec) ; code de sortie non nul.
      System.exit(1);
    }
  }

  private static int importTrello(String file, String owner, PrintStream out, String[] args) {
    CommandConfig.TitleRecorder titles = new CommandConfig.TitleRecorder();
    SpringApplication application =
        command(ImportServiceApplication.class, CommandFlywayStrategyConfig.class);
    application.addInitializers((ConfigurableApplicationContext context) ->
        context.getBeanFactory().addBeanPostProcessor(titles));
    try (ConfigurableApplicationContext context = application.run(args)) {
      return CommandConfig.importRunner(context, titles, out).run(file, owner);
    } catch (RuntimeException e) {
      // Sans message : il pourrait porter une valeur.
      out.println("import.trello : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }

  private static int verify(boolean baseline, String file, PrintStream out, String[] args) {
    try (ConfigurableApplicationContext context = command(CommandConfig.class).run(args)) {
      context.getBean("schemaValidation", Runnable.class).run();
      return new VerifyCommandRunner(context.getBean(VerifyImportInvariantsUseCase.class), out)
          .run(baseline, file);
    } catch (RuntimeException e) {
      out.println("import.verify : erreur technique (" + e.getClass().getSimpleName() + ")");
      return 1;
    }
  }

  private static SpringApplication command(Class<?>... sources) {
    SpringApplication application = new SpringApplication(sources);
    application.setWebApplicationType(WebApplicationType.NONE);
    application.setLogStartupInfo(false);
    // Flyway et Hikari journalisent l'adresse JDBC : la sortie d'une commande n'en porte aucune.
    application.setDefaultProperties(
        Map.of("logging.level.org.flywaydb", "WARN", "logging.level.com.zaxxer.hikari", "WARN"));
    return application;
  }
}
