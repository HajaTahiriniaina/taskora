package com.taskora.board;

import com.taskora.board.adapter.in.cli.UnusedFilesCommand;
import com.taskora.board.config.CommandLineMode;
import java.io.PrintStream;
import java.security.Security;
import java.util.Arrays;
import java.util.OptionalInt;
import java.util.stream.Stream;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** Point d'entrée de board-service (phase 3, B-ADR-12). */
// Pas d'utilisateur en mémoire ni de mot de passe généré : l'authentification est le filtre JWT.
@SpringBootApplication(
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class BoardServiceApplication {

  /**
   * Démarre le service ; avec {@code --board.verify}, {@code --board.outbox-drain} ou {@code
   * --board.unused-files}, exécute la commande sans serveur web ni tâche planifiée et sort avec son
   * code (0, 1 ou 2).
   *
   * @param args arguments de la ligne de commande
   */
  public static void main(String[] args) {
    // D-DNS : un service appelé arrêté ou recréé doit être rejoint vite ; la JVM garderait sinon
    // l'échec de
    // résolution 10 s et l'ancienne adresse 30 s. Lu à la première résolution seulement.
    Security.setProperty("networkaddress.cache.negative.ttl", "0");
    Security.setProperty("networkaddress.cache.ttl", "5");
    launch(args).ifPresent(System::exit);
  }

  /**
   * Lance le service ou la commande demandée, selon {@link CommandLineMode}.
   *
   * <p>Une option apparentée à une commande mais non reconnue est refusée avant tout contexte
   * Spring : la ligne {@code board.command.refused=<option>} (sans valeur) est écrite sur la sortie
   * d'erreur et le code 1 est rendu.
   *
   * @param args arguments de la ligne de commande
   * @return le code de sortie d'une commande ou d'un refus ; vide si le service a démarré
   */
  public static OptionalInt launch(String... args) {
    return switch (CommandLineMode.of(args)) {
      case REFUSED -> {
        System.err.println(
            "board.command.refused=" + CommandLineMode.refusedOption(args).orElse("?"));
        yield OptionalInt.of(1);
      }
      case COMMAND -> {
        if (UnusedFilesCommand.requested(args)) {
          yield OptionalInt.of(unusedFiles(args));
        }
        yield OptionalInt.of(SpringApplication.exit(commandContext(args)));
      }
      case SERVE -> {
        new SpringApplication(BoardServiceApplication.class).run(args);
        yield OptionalInt.empty();
      }
    };
  }

  private static ConfigurableApplicationContext commandContext(String... args) {
    SpringApplication app = new SpringApplication(BoardServiceApplication.class);
    app.setWebApplicationType(WebApplicationType.NONE);
    String[] commandArgs =
        Stream.concat(Arrays.stream(args), Stream.of("--board.outbox.relay.enabled=false"))
            .toArray(String[]::new);
    return app.run(commandArgs);
  }

  /**
   * Nombres seuls sur la sortie standard : les journaux de Spring partent sur l'erreur standard.
   */
  private static int unusedFiles(String... args) {
    PrintStream numbers = System.out;
    System.setOut(System.err);
    try (ConfigurableApplicationContext context = commandContext(args)) {
      return context
          .getBean(UnusedFilesCommand.class)
          .run(new DefaultApplicationArguments(args), System.in, numbers);
    } finally {
      System.setOut(numbers);
    }
  }
}
