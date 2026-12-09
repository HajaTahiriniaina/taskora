package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.PurgeTrashUseCase;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Les 3 routes {@code DELETE /api/trash/{cards,lists,boards}/{id}} (B-ADR-17 point 2) : E12 par
 * {@code PathIdConverter} (après l'authentification), 204 sans corps, corps de la requête jamais
 * lu. Les contrôles d'accès et la purge sont ceux du cas d'utilisation.
 */
@RestController
@RequestMapping("/api/trash")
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
   * {@code purgeTrashedCard}.
   *
   * @param me appelant authentifié
   * @param id identifiant brut
   * @return 204 sans corps
   */
  @DeleteMapping("/cards/{id}")
  public ResponseEntity<Void> purgeCard(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    purge.purgeCard(me.id(), PathIdConverter.card(id));
    return ResponseEntity.noContent().build();
  }

  /**
   * {@code purgeTrashedList}.
   *
   * @param me appelant authentifié
   * @param id identifiant brut
   * @return 204 sans corps
   */
  @DeleteMapping("/lists/{id}")
  public ResponseEntity<Void> purgeList(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    purge.purgeList(me.id(), PathIdConverter.list(id));
    return ResponseEntity.noContent().build();
  }

  /**
   * {@code purgeTrashedBoard}.
   *
   * @param me appelant authentifié
   * @param id identifiant brut
   * @return 204 sans corps
   */
  @DeleteMapping("/boards/{id}")
  public ResponseEntity<Void> purgeBoard(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    purge.purgeBoard(me.id(), PathIdConverter.board(id));
    return ResponseEntity.noContent().build();
  }
}
