package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AddCommentUseCase;
import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.DeleteCommentUseCase;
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
 * Commentaires d'une carte (board-service.yaml, T4). Seuls les octets du corps sont lus ; l'accès
 * est contrôlé par le cas d'utilisation avant l'analyse (B-ADR-3 point 3). Le contenu n'est jamais
 * journalisé.
 */
@RestController
public class CommentController {
  private final AddCommentUseCase addComment;
  private final DeleteCommentUseCase deleteComment;

  public CommentController(AddCommentUseCase addComment, DeleteCommentUseCase deleteComment) {
    this.addComment = addComment;
    this.deleteComment = deleteComment;
  }

  @PostMapping("/api/cards/{id}/comments")
  public ResponseEntity<Map<String, @Nullable Object>> add(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    var card = PathIdConverter.card(id);
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            CardJsonViews.commentCreated(
                addComment.add(me.id(), card, RawJsonBody.of(body).bytes())));
  }

  /** Corps ignoré (ni analysé ni contrôlé, comme Symfony). */
  @DeleteMapping("/api/comments/{id}")
  public ResponseEntity<Void> delete(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    deleteComment.delete(me.id(), PathIdConverter.comment(id));
    return ResponseEntity.noContent().build();
  }
}
