package com.taskora.board.application.port.in;

import com.taskora.board.domain.model.TrelloImportCommand;

/** Écriture en une transaction d'une commande d'import Trello (I-ADR-10). */
public interface ApplyTrelloImportUseCase {

  /**
   * Résultat d'un import.
   *
   * @param created faux pour le rejeu d'une clé déjà appliquée
   * @param boardId tableau
   * @param cardLinks liens internes réécrits
   */
  record Result(boolean created, int boardId, int cardLinks) {}

  /**
   * Applique la commande, une seule fois par clé.
   *
   * @param idempotencyKey clé de l'appelant
   * @param commandSha256 empreinte des octets reçus
   * @param command commande
   * @return résultat écrit ou déjà enregistré
   */
  Result apply(String idempotencyKey, String commandSha256, TrelloImportCommand command);
}
