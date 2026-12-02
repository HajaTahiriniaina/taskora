package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.ListCommandsUseCase;
import com.taskora.board.application.port.in.ListView;
import java.util.LinkedHashMap;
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
 * Écritures sur les listes (board-service.yaml, T2). L'adapter ne lit que les octets du corps
 * ({@link RawJsonBody}) : accès puis analyse sont faits par le cas d'utilisation (B-ADR-3 point 3).
 * Les identifiants de chemin sont convertis en premier (E12).
 */
@RestController
public class ListCommandController {
  private final ListCommandsUseCase lists;

  public ListCommandController(ListCommandsUseCase lists) {
    this.lists = lists;
  }

  @PostMapping("/api/boards/{id}/lists")
  public ResponseEntity<Map<String, @Nullable Object>> create(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var board = PathIdConverter.board(id);
    ListView created = lists.create(me.id(), board, RawJsonBody.of(body).bytes());
    return ResponseEntity.status(HttpStatus.CREATED).body(view(created));
  }

  @PostMapping("/api/boards/{id}/lists/reorder")
  public Map<String, Object> reorder(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var board = PathIdConverter.board(id);
    lists.reorder(me.id(), board, RawJsonBody.of(body).bytes());
    return Map.of("ok", true);
  }

  @PatchMapping("/api/lists/{id}")
  public Map<String, @Nullable Object> update(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var list = PathIdConverter.list(id);
    return view(lists.update(me.id(), list, RawJsonBody.of(body).bytes()));
  }

  @DeleteMapping("/api/lists/{id}")
  public ResponseEntity<Void> trash(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    lists.trash(me.id(), PathIdConverter.list(id));
    return ResponseEntity.noContent().build();
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @PostMapping("/api/lists/{id}/archive")
  public Map<String, @Nullable Object> archive(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return view(lists.archive(me.id(), PathIdConverter.list(id)));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @PostMapping("/api/lists/{id}/restore")
  public Map<String, @Nullable Object> restoreArchived(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return view(lists.restoreArchived(me.id(), PathIdConverter.list(id)));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @PostMapping("/api/trash/lists/{id}/restore")
  public Map<String, @Nullable Object> restoreTrashed(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return view(lists.restoreTrashed(me.id(), PathIdConverter.list(id)));
  }

  /** Liste au format du contrat (schéma {@code List}, ordre de {@code Presenter::list}). */
  static Map<String, @Nullable Object> view(ListView list) {
    Map<String, @Nullable Object> out = new LinkedHashMap<>();
    out.put("id", list.id());
    out.put("title", list.title());
    out.put("position", list.position());
    out.put("color", list.color());
    out.put("archivedAt", JsonViews.date(list.archivedAt()));
    out.put("cardCount", list.cardCount());
    return out;
  }
}
