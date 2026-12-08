package com.taskora.attachment.adapter.in.cli;

import com.taskora.attachment.application.service.StorageCheckService;
import java.io.PrintStream;
import java.nio.file.Path;

/**
 * Commande {@code --attachment.storage-check} (A-ATT-7) : exécute {@link StorageCheckService} et
 * écrit ses lignes sur la sortie standard. Lancée par {@code AttachmentServiceApplication.main}
 * dans un contexte sans serveur web, sans {@code DataSource} ni Flyway.
 */
public final class StorageCheckRunner {
  /** Argument de la ligne de commande. */
  public static final String FLAG = "--attachment.storage-check";

  private final StorageCheckService service;
  private final PrintStream out;

  /**
   * Crée la commande.
   *
   * @param service contrôle du stockage
   * @param out sortie
   */
  public StorageCheckRunner(StorageCheckService service, PrintStream out) {
    this.service = service;
    this.out = out;
  }

  /**
   * Exécute le contrôle.
   *
   * @param workDir dossier temporaire
   * @return code de sortie (0 ou 1)
   */
  public int run(Path workDir) {
    return service.run(workDir, out::println);
  }

  /**
   * Indique si l'argument de la commande est présent.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@link #FLAG} est présent
   */
  public static boolean requested(String... args) {
    for (String arg : args) {
      if (FLAG.equals(arg)) {
        return true;
      }
    }
    return false;
  }
}
