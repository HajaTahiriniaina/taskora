package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.PurgeTrashUseCase;

/**
 * Les 3 routes {@code DELETE /api/trash/{cards,lists,boards}/{id}} (B-ADR-17 point 2) : E12 par
 * {@code PathIdConverter}, 204 sans corps, corps jamais lu. Squelette : ni annotation ni route tant
 * que BackCodeur ne l'a pas écrit.
 */
public class TrashPurgeController {
  private final PurgeTrashUseCase purge;

  /**
   * Crée le contrôleur.
   *
   * @param purge cas d'utilisation
   */
  public TrashPurgeController(PurgeTrashUseCase purge) {
    this.purge = purge;
  }

  /**
   * Squelette.
   *
   * @param id identifiant brut
   */
  public void purgeCard(String id) {
    throw new UnsupportedOperationException("BackCodeur");
  }
}
