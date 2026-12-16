package com.taskora.notification.adapter.in.cli;

import com.taskora.notification.application.port.in.VerifyNotificationInvariantsUseCase;
import java.io.PrintStream;
import java.nio.file.Path;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Commande {@code --notification.verify=baseline|check} (N-ADR-11 point 4, modèle A-ATT-15). Codes
 * : 0 sans hausse (et toujours après {@code baseline}), 2 hausse d'un compteur (en {@code check}),
 * 1 erreur technique. Squelette de T1 (BackTesteur) : la signature est celle de {@code
 * VerifyCommandRunner} d'attachment-service.
 */
public final class VerifyCommandRunner {
  /** Préfixe de l'argument de mode. */
  public static final String MODE_ARG = "--notification.verify=";

  /** Préfixe de l'argument du fichier d'état. */
  public static final String FILE_ARG = "--notification.verify.baseline-file=";

  /**
   * Demande analysée de la ligne de commande.
   *
   * @param baseline vrai pour {@code baseline}, faux pour {@code check}
   * @param file fichier d'état
   */
  public record Request(boolean baseline, Path file) {}

  /**
   * Crée la commande.
   *
   * @param invariants compteurs d'invariants
   * @param out sortie standard
   */
  public VerifyCommandRunner(VerifyNotificationInvariantsUseCase invariants, PrintStream out) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Indique si la commande est demandée.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@link #MODE_ARG} est présent
   */
  public static boolean requested(String... args) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Analyse la ligne de commande.
   *
   * @param args arguments de {@code main}
   * @return demande, ou {@code null} si le mode est inconnu ou le fichier d'état absent
   */
  public static @Nullable Request parse(String... args) {
    throw new UnsupportedOperationException("BackCodeur");
  }

  /**
   * Exécute la commande.
   *
   * @param request demande analysée
   * @return code de sortie (0, 1 ou 2)
   */
  public int run(Request request) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
