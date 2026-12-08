package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.CustomFieldCommandsUseCase;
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
 * Champs personnalisés d'un tableau (board-service.yaml, T3 ; B-ADR-15 point 1). La valeur d'un
 * champ sur une carte relève de {@link CustomValueController}. Seuls les octets du corps sont lus ;
 * les identifiants de chemin sont convertis en premier (E12).
 */
@RestController
public class CustomFieldController {
  private final CustomFieldCommandsUseCase fields;

  public CustomFieldController(CustomFieldCommandsUseCase fields) {
    this.fields = fields;
  }

  @PostMapping("/api/boards/{id}/custom-fields")
  public ResponseEntity<Map<String, @Nullable Object>> create(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var board = PathIdConverter.board(id);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(JsonViews.field(fields.create(me.id(), board, RawJsonBody.of(body).bytes())));
  }

  @PatchMapping("/api/custom-fields/{id}")
  public Map<String, @Nullable Object> update(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var field = PathIdConverter.customField(id);
    return JsonViews.field(fields.update(me.id(), field, RawJsonBody.of(body).bytes()));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @DeleteMapping("/api/custom-fields/{id}")
  public ResponseEntity<Void> delete(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    fields.delete(me.id(), PathIdConverter.customField(id));
    return ResponseEntity.noContent().build();
  }
}
