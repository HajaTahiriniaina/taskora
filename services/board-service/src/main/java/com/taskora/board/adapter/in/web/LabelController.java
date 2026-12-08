package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.LabelCommandsUseCase;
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
 * Étiquettes (board-service.yaml, T3). Seuls les octets du corps sont lus ; l'accès est contrôlé
 * par le cas d'utilisation avant l'analyse (B-ADR-3 point 3).
 */
@RestController
public class LabelController {
  private final LabelCommandsUseCase labels;

  public LabelController(LabelCommandsUseCase labels) {
    this.labels = labels;
  }

  @PostMapping("/api/boards/{id}/labels")
  public ResponseEntity<Map<String, @Nullable Object>> create(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var board = PathIdConverter.board(id);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(JsonViews.label(labels.create(me.id(), board, RawJsonBody.of(body).bytes())));
  }

  @PatchMapping("/api/labels/{id}")
  public Map<String, @Nullable Object> update(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var label = PathIdConverter.label(id);
    return JsonViews.label(labels.update(me.id(), label, RawJsonBody.of(body).bytes()));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @DeleteMapping("/api/labels/{id}")
  public ResponseEntity<Void> delete(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    labels.delete(me.id(), PathIdConverter.label(id));
    return ResponseEntity.noContent().build();
  }
}
