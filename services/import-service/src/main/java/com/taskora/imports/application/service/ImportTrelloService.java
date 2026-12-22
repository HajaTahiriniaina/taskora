package com.taskora.imports.application.service;

import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import com.taskora.imports.application.port.out.BoardImportPort;
import com.taskora.imports.application.port.out.KnownUsersPort;
import com.taskora.imports.application.port.out.LegacyClockPort;
import com.taskora.imports.domain.trello.TrelloExportParser;
import org.checkerframework.checker.nullness.qual.Nullable;

/** Analyse, puis un seul appel à board-service ; aucun appel si l'export est invalide. */
public class ImportTrelloService implements ImportTrelloExportUseCase {
  private final TrelloExportParser parser;
  private final KnownUsersPort knownUsers;
  private final BoardImportPort board;
  private final LegacyClockPort clock;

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
      LegacyClockPort clock) {
    this.parser = parser;
    this.knownUsers = knownUsers;
    this.board = board;
    this.clock = clock;
  }

  @Override
  public Outcome importExport(long ownerId, @Nullable Object json) {
    TrelloExportParser.Parsed parsed =
        parser.parse(json, ownerId, knownUsers.knownUsers(ownerId), clock.now());
    BoardImportPort.Result result = board.apply(parsed.command());
    return new Outcome(result.boardId(), parsed.report().withCardLinks(result.cardLinks()));
  }
}
