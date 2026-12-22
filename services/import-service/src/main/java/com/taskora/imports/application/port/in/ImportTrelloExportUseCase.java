package com.taskora.imports.application.port.in;

import com.taskora.imports.domain.model.ImportReport;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Import d'un export Trello déjà décodé (IF4–IF15). */
public interface ImportTrelloExportUseCase {
  /**
   * Résultat de l'import.
   *
   * @param boardId tableau créé
   * @param report rapport complet (avec {@code cardLinks} de board-service)
   */
  record Outcome(long boardId, ImportReport report) {}

  /**
   * Analyse puis écrit (par board-service) un tableau.
   *
   * @param ownerId importateur
   * @param json export décodé (I-ADR-1 point 5)
   * @return tableau et rapport
   * @throws com.taskora.imports.domain.model.ImportValidationException export invalide
   */
  Outcome importExport(long ownerId, @Nullable Object json);
}
