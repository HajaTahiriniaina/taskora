package com.taskora.imports.domain.model;

import java.util.List;

/**
 * Rapport d'import (trello-import.md §2) : champs dans l'ordre de Symfony. {@code cardLinks} est
 * rendu par board-service (I-ADR-3 point 4) ; l'analyseur le laisse à 0.
 */
public record ImportReport(
    int lists,
    int cards,
    int labels,
    int comments,
    int history,
    int commentsInTrello,
    int attachments,
    int files,
    long filesBytes,
    int filesMalicious,
    int cardLinks,
    int assignments,
    int archivedLists,
    int skippedArchivedLists,
    int archivedCards,
    int skippedArchivedCards,
    List<String> membersMatched,
    List<String> membersUnmatched,
    int nextCardNumber) {

  /**
   * Copie avec le nombre de liens réécrits rendu par board-service.
   *
   * @param links nombre de réécritures
   * @return rapport complété
   */
  public ImportReport withCardLinks(int links) {
    return new ImportReport(
        lists,
        cards,
        labels,
        comments,
        history,
        commentsInTrello,
        attachments,
        files,
        filesBytes,
        filesMalicious,
        links,
        assignments,
        archivedLists,
        skippedArchivedLists,
        archivedCards,
        skippedArchivedCards,
        membersMatched,
        membersUnmatched,
        nextCardNumber);
  }
}
