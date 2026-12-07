package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.ChecklistCommandsUseCase;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Checklist d'une carte (board-service.yaml, T3). Seuls les octets du corps sont lus ; l'accès est
 * contrôlé par le cas d'utilisation avant l'analyse (B-ADR-3 point 3).
 */
@RestController
public class ChecklistController {
  private final ChecklistCommandsUseCase checklist;

  public ChecklistController(ChecklistCommandsUseCase checklist) {
    this.checklist = checklist;
  }

  @PostMapping("/api/cards/{id}/checklist")
  public ResponseEntity<Map<String, @Nullable Object>> add(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var card = PathIdConverter.card(id);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            CardJsonViews.checklistItem(
                checklist.add(me.id(), card, RawJsonBody.of(body).bytes())));
  }

  @PatchMapping("/api/checklist/{id}")
  public Map<String, @Nullable Object> update(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var item = PathIdConverter.checklistItem(id);
    return CardJsonViews.checklistItem(
        checklist.update(me.id(), item, RawJsonBody.of(body).bytes()));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @DeleteMapping("/api/checklist/{id}")
  public ResponseEntity<Void> delete(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    checklist.delete(me.id(), PathIdConverter.checklistItem(id));
    return ResponseEntity.noContent().build();
  }
}
