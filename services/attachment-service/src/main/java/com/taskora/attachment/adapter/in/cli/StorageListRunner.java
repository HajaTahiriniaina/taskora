package com.taskora.attachment.adapter.in.cli;

import com.taskora.attachment.application.port.out.StorageUnavailableException;
import com.taskora.attachment.application.service.ListStoredFilesService;
import java.io.PrintStream;
import java.util.List;

/**
 * Commande {@code --attachment.storage-list} (SC-ATTACH-070) : une clé par ligne, puis {@code fin
 * <nombre>}. La ligne de fin n'est écrite que si tout le stockage a été lu : board-service refuse
 * une liste sans elle ({@code docs/contracts/fixtures/stored-files}). Les nombres et les erreurs
 * vont sur l'erreur standard, sans aucune clé.
 */
public final class StorageListRunner {
  /** Argument de la ligne de commande. */
  public static final String FLAG = "--attachment.storage-list";

  private final ListStoredFilesService service;
  private final PrintStream out;
  private final PrintStream err;

  /**
   * Crée la commande.
   *
   * @param service parcours du stockage
   * @param out sortie de la liste seule
   * @param err nombres et erreurs
   */
  public StorageListRunner(ListStoredFilesService service, PrintStream out, PrintStream err) {
    this.service = service;
    this.out = out;
    this.err = err;
  }

  /**
   * Écrit la liste.
   *
   * @return code de sortie : 0 si la liste est entière, 1 sinon
   */
  public int run() {
    ListStoredFilesService.Counts counts;
    try {
      counts = service.list(this::line);
    } catch (StorageUnavailableException e) {
      err.println("Échec : " + e.getMessage());
      return 1;
    } catch (RuntimeException e) {
      err.println("Échec : " + e.getClass().getSimpleName());
      return 1;
    }
    line("fin " + counts.listed());
    if (out.checkError()) {
      err.println("Échec : la liste n'a pas pu être écrite en entier.");
      return 1;
    }
    err.println(
        "Fichiers listés : "
            + counts.listed()
            + " ; de moins de 7 jours, ignorés : "
            + counts.recent()
            + " ; étrangers à Taskora ou d'un autre préfixe, ignorés : "
            + counts.foreign());
    return 0;
  }

  /** Saut de ligne fixe : le format ne dépend pas du système. */
  private void line(String text) {
    out.print(text + "\n");
  }

  /**
   * Indique si l'argument de la commande est présent.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@link #FLAG} est présent
   */
  public static boolean requested(String... args) {
    return List.of(args).contains(FLAG);
  }
}
