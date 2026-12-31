package com.taskora.board.adapter.in.cli;

import com.taskora.board.application.port.in.ReleaseUnusedFilesUseCase;
import com.taskora.board.application.port.in.UnusedFilesReport;
import com.taskora.board.application.port.in.UnusedFilesReport.Outcome;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.Serial;
import java.util.List;
import java.util.OptionalInt;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;

/**
 * Commande {@code --board.unused-files=count|delete} (SC-TRASH-024, SC-TRASH-025), avec {@code
 * --board.unused-files.confirm=<nombre>} pour {@code delete}. Liste des fichiers sur l'entrée
 * standard ({@link StoredFilesList}). Sortie : des nombres et un code de refus, jamais une clé.
 * Code de sortie : 0 fait ; 2 confirmation manquante ou différente ; 1 liste, option ou base en
 * erreur.
 *
 * <p>Lancée par {@code BoardServiceApplication}, qui garde la sortie standard pour elle seule.
 */
public final class UnusedFilesCommand {
  static final String UNUSED_FILES = "board.unused-files";
  static final String CONFIRM = "board.unused-files.confirm";
  static final int OK = 0;
  static final int ERROR = 1;
  static final int REFUSED = 2;

  private final ReleaseUnusedFilesUseCase unusedFiles;

  /**
   * Crée la commande.
   *
   * @param unusedFiles recherche et suppression des fichiers orphelins
   */
  public UnusedFilesCommand(ReleaseUnusedFilesUseCase unusedFiles) {
    this.unusedFiles = unusedFiles;
  }

  /**
   * Indique si la commande est demandée.
   *
   * @param args arguments de {@code main}
   * @return vrai si {@code --board.unused-files} est présent
   */
  public static boolean requested(String... args) {
    return new DefaultApplicationArguments(args).containsOption(UNUSED_FILES);
  }

  /**
   * Exécute la commande.
   *
   * @param args options
   * @param in liste des fichiers
   * @param out nombres
   * @return code de sortie (0, 1 ou 2)
   */
  public int run(ApplicationArguments args, InputStream in, PrintStream out) {
    try {
      boolean delete = delete(args);
      OptionalInt confirmed = confirmed(args, delete);
      List<String> keys = StoredFilesList.read(in);
      UnusedFilesReport report =
          delete ? unusedFiles.release(keys, confirmed) : unusedFiles.count(keys);
      return print(report, out);
    } catch (InvalidOptionException e) {
      out.println("fichiers.refus=option-invalide");
    } catch (StoredFilesList.InvalidListException e) {
      out.println("fichiers.refus=" + e.getMessage());
    } catch (IOException | RuntimeException e) {
      // Classe seule : le message d'une erreur SQL pourrait citer une clé.
      out.println("fichiers.erreur=" + e.getClass().getSimpleName());
    }
    return ERROR;
  }

  private static int print(UnusedFilesReport report, PrintStream out) {
    out.println("fichiers.total=" + report.total());
    out.println("fichiers.utilises=" + report.used());
    out.println("fichiers.inutilises=" + report.unused());
    out.println("fichiers.confirmation-requise=" + (report.confirmationRequired() ? 1 : 0));
    Outcome outcome = report.outcome();
    if (outcome == Outcome.CONFIRMATION_REQUIRED || outcome == Outcome.CONFIRMATION_MISMATCH) {
      out.println(
          "fichiers.refus="
              + (outcome == Outcome.CONFIRMATION_REQUIRED
                  ? "confirmation-requise"
                  : "confirmation-differente"));
      return REFUSED;
    }
    if (outcome == Outcome.RELEASED) {
      out.println("fichiers.envoyes=" + report.unused());
    }
    return OK;
  }

  private static boolean delete(ApplicationArguments args) {
    return switch (single(args, UNUSED_FILES)) {
      case "count" -> false;
      case "delete" -> true;
      default -> throw new InvalidOptionException();
    };
  }

  private static OptionalInt confirmed(ApplicationArguments args, boolean delete) {
    if (!args.containsOption(CONFIRM)) {
      return OptionalInt.empty();
    }
    String value = single(args, CONFIRM);
    if (!delete || !value.matches("[0-9]{1,9}")) {
      throw new InvalidOptionException();
    }
    return OptionalInt.of(Integer.parseInt(value));
  }

  private static String single(ApplicationArguments args, String name) {
    List<String> values = args.getOptionValues(name);
    if (values == null || values.size() != 1) {
      throw new InvalidOptionException();
    }
    return values.getFirst();
  }

  /** Option absente, répétée ou de valeur inconnue. */
  private static final class InvalidOptionException extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;
  }
}
