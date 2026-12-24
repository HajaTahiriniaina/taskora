package com.taskora.imports.adapter.in.cli;

import com.taskora.imports.adapter.json.ExportJson;
import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import com.taskora.imports.application.port.out.BoardImportException;
import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.ImportValidationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Commande {@code --import.trello=<fichier> --import.owner=<e-mail>} (I-ADR-13) : même cas
 * d'utilisation et mêmes bornes que la route HTTP. Sortie comme {@code app:import-trello} de
 * Symfony ; codes 0 (importé) ou 1. Le titre et l'e-mail vont sur la sortie, jamais dans les
 * journaux.
 */
public final class ImportCommandRunner {
  private static final int MAX_BYTES = 20 * 1024 * 1024;
  private static final String TOO_BIG = "Fichier trop volumineux (20 Mo max).";
  private static final String MAYBE_APPLIED =
      "Réponse de board-service perdue : le tableau a peut-être été créé."
          + " Vérifiez dans Taskora avant de relancer la commande.";
  private static final String NOT_SENT =
      "board-service injoignable : rien n'a été envoyé, aucun tableau n'a été créé."
          + " Vous pouvez relancer la commande.";

  private final ImportTrelloExportUseCase useCase;
  private final Function<String, OptionalLong> owners;
  private final Supplier<String> importedTitle;
  private final PrintStream out;

  /**
   * Crée la commande.
   *
   * @param useCase cas d'utilisation
   * @param owners identifiant du compte d'un e-mail
   * @param importedTitle titre du tableau envoyé à board-service, lu après l'import
   * @param out sortie standard
   */
  public ImportCommandRunner(
      ImportTrelloExportUseCase useCase,
      Function<String, OptionalLong> owners,
      Supplier<String> importedTitle,
      PrintStream out) {
    this.useCase = useCase;
    this.owners = owners;
    this.importedTitle = importedTitle;
    this.out = out;
  }

  /**
   * Importe un export.
   *
   * @param file chemin du fichier, tel que saisi
   * @param email e-mail du propriétaire
   * @return code de sortie (0 ou 1)
   */
  public int run(String file, String email) {
    OptionalLong owner = owners.apply(email);
    if (owner.isEmpty()) {
      return failure("Aucun compte pour " + email);
    }
    byte[] content;
    try (InputStream in = Files.newInputStream(Path.of(file))) {
      content = in.readNBytes(MAX_BYTES + 1);
    } catch (IOException | InvalidPathException e) {
      return failure("Fichier illisible : " + file);
    }
    if (content.length > MAX_BYTES) {
      return failure(TOO_BIG);
    }
    try {
      ImportTrelloExportUseCase.Outcome outcome =
          useCase.importExport(owner.getAsLong(), ExportJson.decode(content));
      out.println(
          "Tableau #" + outcome.boardId() + " « " + line(importedTitle.get()) + " » importé.");
      report(outcome.report()).forEach((key, value) -> out.println(key + " : " + value));
      return 0;
    } catch (ImportValidationException e) {
      return failure(String.valueOf(e.getMessage()));
    } catch (BoardImportException e) {
      if (e.notSent()) {
        return failure(NOT_SENT);
      }
      if (!e.maybeApplied()) {
        throw e;
      }
      return failure(MAYBE_APPLIED);
    }
  }

  private int failure(String message) {
    out.println(message);
    return 1;
  }

  /** Clés et ordre du rapport de Symfony. */
  private static Map<String, Object> report(ImportReport r) {
    Map<String, Object> values = new LinkedHashMap<>();
    values.put("lists", r.lists());
    values.put("cards", r.cards());
    values.put("labels", r.labels());
    values.put("comments", r.comments());
    values.put("history", r.history());
    values.put("commentsInTrello", r.commentsInTrello());
    values.put("attachments", r.attachments());
    values.put("files", r.files());
    values.put("filesBytes", r.filesBytes());
    values.put("filesMalicious", r.filesMalicious());
    values.put("cardLinks", r.cardLinks());
    values.put("assignments", r.assignments());
    values.put("archivedLists", r.archivedLists());
    values.put("skippedArchivedLists", r.skippedArchivedLists());
    values.put("archivedCards", r.archivedCards());
    values.put("skippedArchivedCards", r.skippedArchivedCards());
    values.put("membersMatched", names(r.membersMatched()));
    values.put("membersUnmatched", names(r.membersUnmatched()));
    values.put("nextCardNumber", r.nextCardNumber());
    return values;
  }

  private static String names(List<String> names) {
    return line(String.join(", ", names));
  }

  /** Une valeur venue de l'export ne commande pas le terminal et tient sur sa ligne. */
  private static String line(String value) {
    return value.replaceAll("\\p{Cntrl}", " ");
  }
}
