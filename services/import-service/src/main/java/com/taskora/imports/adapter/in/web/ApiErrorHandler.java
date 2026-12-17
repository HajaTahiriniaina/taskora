package com.taskora.imports.adapter.in.web;

import com.taskora.imports.domain.client.TrelloCheckException;
import com.taskora.imports.domain.model.ImportValidationException;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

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
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }

  /**
   * 422 ou 502.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(TrelloCheckException.class)
  public ResponseEntity<Map<String, String>> trello(TrelloCheckException e) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
