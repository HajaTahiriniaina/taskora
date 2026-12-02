package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.CardPlacementUseCase;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Création, déplacement, archivage et corbeille des cartes (board-service.yaml, T2). L'adapter ne
 * lit que les octets du corps ({@link RawJsonBody}) : accès puis analyse sont faits par le cas
 * d'utilisation (B-ADR-3 point 3). Les identifiants de chemin sont convertis en premier (E12).
 */
@RestController
public class CardPlacementController {
  private final CardPlacementUseCase cards;

  public CardPlacementController(CardPlacementUseCase cards) {
    this.cards = cards;
  }

  @PostMapping("/api/lists/{id}/cards")
  public ResponseEntity<Map<String, @Nullable Object>> create(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var list = PathIdConverter.list(id);
    var created = cards.create(me.id(), list, RawJsonBody.of(body).bytes());
    return ResponseEntity.status(HttpStatus.CREATED).body(CardJsonViews.card(created));
  }

  @PostMapping("/api/cards/{id}/move")
  public Map<String, Object> move(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var card = PathIdConverter.card(id);
    CardPlacementUseCase.Moved moved = cards.move(me.id(), card, RawJsonBody.of(body).bytes());
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", moved.id());
    out.put("listId", moved.listId());
    out.put("position", moved.position());
    return out;
  }

  @DeleteMapping("/api/cards/{id}")
  public ResponseEntity<Void> trash(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    cards.trash(me.id(), PathIdConverter.card(id));
    return ResponseEntity.noContent().build();
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @PostMapping("/api/cards/{id}/archive")
  public Map<String, @Nullable Object> archive(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return CardJsonViews.detail(cards.archive(me.id(), PathIdConverter.card(id)));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @PostMapping("/api/cards/{id}/restore")
  public Map<String, @Nullable Object> restoreArchived(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return CardJsonViews.detail(cards.restoreArchived(me.id(), PathIdConverter.card(id)));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @PostMapping("/api/trash/cards/{id}/restore")
  public Map<String, @Nullable Object> restoreTrashed(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return CardJsonViews.detail(cards.restoreTrashed(me.id(), PathIdConverter.card(id)));
  }
}
