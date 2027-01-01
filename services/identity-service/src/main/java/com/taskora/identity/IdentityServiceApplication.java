package com.taskora.identity;

import com.taskora.identity.adapter.in.cli.AccountLinkRunner;
import java.security.Security;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.stream.Stream;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** Point d'entrée d'identity-service. */
// Pas d'utilisateur en mémoire ni de mot de passe généré : l'authentification est le filtre JWT.
@SpringBootApplication(
    excludeName =
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration")
public class IdentityServiceApplication {
  private static final String RELAY_PROPERTY = "identity.outbox.relay.enabled";
  private static final String PURGE_PROPERTY = "identity.session-purge.enabled";

  /**
   * Démarre le service HTTP, ou exécute la commande ponctuelle demandée et sort avec son code.
   *
   * @param args arguments de la ligne de commande Spring Boot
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
   * Lance le service ; avec {@code --identity.legacy-import=run|verify}, {@code
   * --identity.outbox-drain}, {@code --identity.invite=ADRESSE} ou {@code
   * --identity.reset-link=ADRESSE}, exécute la commande sans serveur web ni tâche planifiée.
   *
   * <p>Une option apparentée aux deux commandes de lien (avec deux tirets, un seul ou aucun, quelle
   * que soit la casse) mais mal écrite, répétée ou combinée à une autre commande est refusée avant
   * tout contexte Spring, sans citer sa valeur.
   *
   * @param args arguments de la ligne de commande Spring Boot
   * @return le code de sortie d'une commande ou d'un refus ; vide si le service a démarré
   */
  public static OptionalInt launch(String... args) {
    List<String> linkArgs =
        Arrays.stream(args).filter(IdentityServiceApplication::looksLikeLinkOption).toList();
    boolean batch =
        Arrays.stream(args)
            .anyMatch(a ->
                a.startsWith("--identity.legacy-import")
                    || a.startsWith("--identity.outbox-drain"));
    boolean link = !linkArgs.isEmpty();
    if (link && (batch || linkArgs.size() > 1 || !isLinkOption(linkArgs.getFirst()))) {
      System.err.println(
          "Commande refusée : --identity.invite=ADRESSE ou --identity.reset-link=ADRESSE, seule.");
      return OptionalInt.of(1);
    }
    SpringApplication app = new SpringApplication(IdentityServiceApplication.class);
    if (!link && !batch) {
      app.run(args);
      return OptionalInt.empty();
    }
    // Commande ponctuelle : sans serveur web ni tâche planifiée. Les options passent en argument :
    // application.yml l'emporterait sur une propriété par défaut. De même, une propriété
    // spring.main.* écraserait setWebApplicationType : l'argument ajouté ici prime sur
    // l'environnement et les propriétés système.
    app.setWebApplicationType(WebApplicationType.NONE);
    String[] commandArgs =
        Stream.concat(
                Arrays.stream(args).filter(a -> !isOverriddenByCommand(a)),
                Stream.of(
                    "--" + RELAY_PROPERTY + "=false",
                    "--" + PURGE_PROPERTY + "=false",
                    "--spring.main.web-application-type=none"))
            .toArray(String[]::new);
    try {
      ConfigurableApplicationContext context = app.run(commandArgs);
      return OptionalInt.of(SpringApplication.exit(context));
    } catch (RuntimeException e) {
      if (!link) {
        throw e;
      }
      // Spring Boot a déjà journalisé la cause du démarrage refusé.
      return OptionalInt.of(1);
    }
  }

  private static boolean isOverriddenByCommand(String arg) {
    return arg.startsWith("--" + RELAY_PROPERTY + "=")
        || arg.startsWith("--" + PURGE_PROPERTY + "=")
        || arg.toLowerCase(Locale.ROOT).startsWith("--spring.main.web");
  }

  /** Les propriétés identity.invitations.* du service ne sont pas des commandes. */
  private static boolean looksLikeLinkOption(String arg) {
    String name = arg.replaceFirst("^-+", "").split("=", 2)[0].toLowerCase(Locale.ROOT);
    return (name.startsWith("identity.reset") || name.startsWith("identity.invit"))
        && !name.startsWith("identity.invitations.");
  }

  /** Seules écritures acceptées : deux tirets, nom exact, avec ou sans « = ». */
  private static boolean isLinkOption(String arg) {
    String name = arg.split("=", 2)[0];
    return name.equals("--" + AccountLinkRunner.INVITE_OPTION)
        || name.equals("--" + AccountLinkRunner.RESET_OPTION);
  }
}
