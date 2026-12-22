package com.taskora.imports.application.port.out;

import com.taskora.imports.domain.model.TrelloImportCommand;

/** Appel de {@code POST /internal/imports/trello} de board-service (hors transaction, R-I4). */
public interface BoardImportPort {
  /**
   * Résultat de board-service.
   *
   * @param boardId tableau créé
   * @param cardLinks liens internes réécrits
   */
  record Result(long boardId, int cardLinks) {}

  /**
   * Applique la commande en une transaction.
   *
   * @param command commande
   * @return tableau et nombre de liens réécrits
   */
  Result apply(TrelloImportCommand command);
}
