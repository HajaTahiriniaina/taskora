package com.taskora.imports.adapter.in.web;

import com.taskora.imports.domain.client.TrelloCheckException;
import com.taskora.imports.domain.model.ImportValidationException;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Erreurs au format de Symfony : {@code {"error": "<message>"}}. */
@RestControllerAdvice
public class ApiErrorHandler {
  /**
   * 400.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(ImportValidationException.class)
  public ResponseEntity<Map<String, String>> validation(ImportValidationException e) {
    return error(400, String.valueOf(e.getMessage()));
  }

  /**
   * 422 ou 502.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(TrelloCheckException.class)
  public ResponseEntity<Map<String, String>> trello(TrelloCheckException e) {
    return error(e.status(), String.valueOf(e.getMessage()));
  }

  /**
   * Envoi au-delà de la limite multipart : 400, comme Symfony, jamais 413.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(MaxUploadSizeExceededException.class)
  public ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException e) {
    return error(400, ImportController.TOO_BIG);
  }

  private static ResponseEntity<Map<String, String>> error(int status, String message) {
    return ResponseEntity.status(status).body(Map.of("error", message));
  }
}
