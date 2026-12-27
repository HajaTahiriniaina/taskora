package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AbandonTrelloFilesUseCase;
import com.taskora.board.domain.exception.ValidationException;
import com.taskora.board.domain.model.BoardId;
import com.taskora.board.domain.model.TrelloLink;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /internal/imports/trello/{boardId}/abandon} (I-ADR-16). Ordre : secret (chaîne de
 * sécurité), taille annoncée, identifiant, corps lu et compté, puis une transaction.
 */
@RestController
public class TrelloAbandonController {
  private static final long MAX_BODY = 4L * 1024 * 1024;

  private final AbandonTrelloFilesUseCase abandon;

  public TrelloAbandonController(AbandonTrelloFilesUseCase abandon) {
    this.abandon = abandon;
  }

  /** 204, ou 400 / 413 sans rien écrire. */
  @PostMapping("/internal/imports/trello/{boardId}/abandon")
  public ResponseEntity<Map<String, String>> abandon(
      @PathVariable("boardId") String boardId, HttpServletRequest request) throws IOException {
    if (request.getContentLengthLong() > MAX_BODY) {
      return tooLarge();
    }
    BoardId board = PathIdConverter.board(boardId);
    TrelloImportController.BoundedInputStream body =
        new TrelloImportController.BoundedInputStream(request.getInputStream(), MAX_BODY);
    List<TrelloLink> links;
    try {
      links = TrelloAbandonReader.read(body);
    } catch (ValidationException e) {
      if (body.exceeded) {
        return tooLarge();
      }
      throw e;
    }
    abandon.abandon(board, links);
    return ResponseEntity.noContent().build();
  }

  private static ResponseEntity<Map<String, String>> tooLarge() {
    return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("error", ErrorMessages.IMPORT_TOO_LARGE));
  }
}
