package com.taskora.imports.config;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.boot.DefaultApplicationArguments;

/**
 * Lecture stricte de la ligne de commande (I-ADR-13 point 4, SC-IMPORT-051). Est apparentée à une
 * commande toute option dont le nom commence, sans tenir compte de la casse, par {@code import.} ou
 * {@code import-} : inconnue, incomplète, répétée ou combinée, elle est refusée. Les variables
 * d'environnement ne comptent pas.
 */
public final class CommandLineMode {
  private static final String TRELLO = "import.trello";
  private static final String OWNER = "import.owner";
  private static final String VERIFY = "import.verify";
  private static final String BASELINE_FILE = "import.verify.baseline-file";

  /** Ce que demande la ligne de commande. */
  public sealed interface Mode {}

  /** Démarrage normal du service. */
  public record Serve() implements Mode {}

  /**
   * Import d'un fichier.
   *
   * @param file chemin du fichier
   * @param owner e-mail du propriétaire
   */
  public record Import(String file, String owner) implements Mode {}

  /**
   * Contrôle des invariants.
   *
   * @param baseline vrai pour {@code baseline}, faux pour {@code check}
   * @param file fichier d'état
   */
  public record Verify(boolean baseline, String file) implements Mode {}

  /**
   * Refus avant tout contexte Spring.
   *
   * @param option nom de l'option en cause, sans valeur
   */
  public record Refused(String option) implements Mode {}

  private CommandLineMode() {}

  /**
   * Analyse les arguments de {@code main}.
   *
   * @param args arguments
   * @return mode demandé
   */
  public static Mode of(String... args) {
    DefaultApplicationArguments arguments = new DefaultApplicationArguments(args);
    List<String> related =
        arguments.getOptionNames().stream().filter(CommandLineMode::related).sorted().toList();
    if (related.isEmpty()) {
      return new Serve();
    }
    if (Set.copyOf(related).equals(Set.of(TRELLO, OWNER))) {
      String file = single(arguments, TRELLO);
      String owner = single(arguments, OWNER);
      if (file != null && owner != null) {
        return new Import(file, owner);
      }
    } else if (Set.copyOf(related).equals(Set.of(VERIFY, BASELINE_FILE))) {
      String mode = single(arguments, VERIFY);
      String file = single(arguments, BASELINE_FILE);
      if (file != null && ("baseline".equals(mode) || "check".equals(mode))) {
        return new Verify("baseline".equals(mode), file);
      }
    }
    return new Refused(String.join(", ", related));
  }

  private static boolean related(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    return lower.startsWith("import.") || lower.startsWith("import-");
  }

  private static @Nullable String single(DefaultApplicationArguments arguments, String name) {
    List<String> values = arguments.getOptionValues(name);
    if (values == null || values.size() != 1 || values.getFirst().isEmpty()) {
      return null;
    }
    return values.getFirst();
  }
}
