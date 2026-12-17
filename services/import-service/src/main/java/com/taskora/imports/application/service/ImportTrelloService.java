package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.application.port.out.LegacyClockPort;
import com.taskora.imports.domain.trello.TrelloExportParser;

/** Analyse, puis un seul appel à board-service ; aucun appel si l'export est invalide. */
public class ImportTrelloService implements ImportTrelloExportUseCase {
  /**
   * Assemble le cas d'utilisation.
   *
   * @param parser analyseur
   * @param knownUsers utilisateurs rapprochables
   * @param board port de board-service
   * @param clock horloge
   */
  public ImportTrelloService(
      TrelloExportParser parser,
      KnownUsersPort knownUsers,
      BoardImportPort board,
      LegacyClockPort clock) {}

  @Override
  public Outcome importExport(long ownerId, Object json) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
