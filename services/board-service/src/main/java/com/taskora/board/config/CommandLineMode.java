package com.taskora.board.config;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.env.CommandLinePropertySource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SimpleCommandLinePropertySource;

/**
 * Prédicat unique du « mode commande » de board-service (m2, rattaché à N3 / U14-T3). Seules les
 * options de la ligne de commande comptent, jamais les variables d'environnement ni les propriétés
 * système. Les noms d'options sont analysés comme Spring le fait ({@link
 * SimpleCommandLinePropertySource#getPropertyNames()}).
 *
 * <p>Une option est « apparentée » à une commande si son nom commence, sans tenir compte de la
 * casse, par {@code board.verify} ou {@code board.outbox-drain}. Seules {@code board.verify},
 * {@code board.verify.baseline-file} et {@code board.outbox-drain} (casse exacte) sont autorisées ;
 * toute autre option apparentée (préfixe seul, faute de frappe, casse différente) est refusée.
 *
 * <p>{@code BoardServiceApplication} et {@code CommandFlywayStrategyConfig.CommandMode} appliquent
 * tous deux cette règle, via {@link #of(String...)} et {@link #of(Environment)}.
 */
public final class CommandLineMode {

  /** Option de la commande {@code verify}. */
  private static final String VERIFY = "board.verify";

  /** Option de la commande {@code outbox-drain}. */
  private static final String DRAIN = "board.outbox-drain";

  /** Option complémentaire de {@code verify}. */
  private static final String BASELINE_FILE = "board.verify.baseline-file";

  private static final Set<String> ALLOWED = Set.of(VERIFY, BASELINE_FILE, DRAIN);

  /** Mode de démarrage déduit de la ligne de commande. */
  public enum Mode {
    /** Démarrage normal du service. */
    SERVE,
    /** Exécution d'une commande ({@code verify} ou {@code outbox-drain}). */
    COMMAND,
    /** Option apparentée à une commande mais non reconnue : démarrage refusé. */
    REFUSED
  }

  private CommandLineMode() {}

  /**
   * Détermine le mode à partir des arguments bruts de {@code main}.
   *
   * @param args arguments de la ligne de commande (éventuellement vide)
   * @return le mode de démarrage
   */
  public static Mode of(String... args) {
    return modeOf(namesOf(args));
  }

  /**
   * Détermine le mode à partir de la seule source {@code commandLineArgs} de l'environnement.
   *
   * @param env environnement Spring
   * @return le mode ; {@link Mode#SERVE} si la source est absente ou l'environnement non
   *     configurable
   */
  public static Mode of(Environment env) {
    return modeOf(namesOf(env));
  }

  /**
   * Première option apparentée refusée, telle que saisie et sans valeur.
   *
   * @param args arguments de la ligne de commande
   * @return le nom refusé, vide si le mode n'est pas {@link Mode#REFUSED}
   */
  public static Optional<String> refusedOption(String... args) {
    List<String> names = namesOf(args);
    if (modeOf(names) != Mode.REFUSED) {
      return Optional.empty();
    }
    return names.stream()
        .filter(CommandLineMode::related)
        .filter(n -> !ALLOWED.contains(n))
        .findFirst()
        .or(() -> names.stream().filter(CommandLineMode::related).findFirst());
  }

  private static Mode modeOf(List<String> names) {
    boolean related = false;
    boolean forbidden = false;
    boolean command = false;
    for (String name : names) {
      if (!related(name)) {
        continue;
      }
      related = true;
      if (!ALLOWED.contains(name)) {
        forbidden = true;
      } else if (!BASELINE_FILE.equals(name)) {
        command = true;
      }
    }
    if (forbidden || (related && !command)) {
      return Mode.REFUSED;
    }
    return command ? Mode.COMMAND : Mode.SERVE;
  }

  private static boolean related(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    return lower.startsWith(VERIFY) || lower.startsWith(DRAIN);
  }

  private static List<String> namesOf(String[] args) {
    return List.of(new SimpleCommandLinePropertySource(args).getPropertyNames());
  }

  private static List<String> namesOf(Environment env) {
    if (!(env instanceof ConfigurableEnvironment configurable)) {
      return List.of();
    }
    PropertySource<?> source =
        configurable
            .getPropertySources()
            .get(CommandLinePropertySource.COMMAND_LINE_PROPERTY_SOURCE_NAME);
    if (source instanceof EnumerablePropertySource<?> enumerable) {
      return List.of(enumerable.getPropertyNames());
    }
    return List.of();
  }
}
