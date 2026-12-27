package com.taskora.imports.adapter.in.web;

import com.taskora.imports.application.port.out.BoardImportException;
import com.taskora.imports.domain.client.TrelloCheckException;
import com.taskora.imports.domain.file.TrelloFilesRefusedException;
import com.taskora.imports.domain.model.ImportValidationException;
import java.util.Arrays;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/** Erreurs au format de Symfony : {@code {"error": "<message>"}}. */
@RestControllerAdvice
public class ApiErrorHandler {
  private static final String INTERNAL = "Erreur interne du serveur.";
  private static final Logger LOG = LoggerFactory.getLogger(ApiErrorHandler.class);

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
   * 404 ou 403 sur les fichiers Trello d'un tableau.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(TrelloFilesRefusedException.class)
  public ResponseEntity<Map<String, String>> refused(TrelloFilesRefusedException e) {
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

  /**
   * Envoi multipart illisible (coupé, mal formé) : aucun fichier reçu.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(MultipartException.class)
  public ResponseEntity<Map<String, String>> unreadable(MultipartException e) {
    return error(400, ImportController.MISSING);
  }

  /**
   * Commande non appliquée par board-service : 500, seul son statut est journalisé.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(BoardImportException.class)
  public ResponseEntity<Map<String, String>> board(BoardImportException e) {
    LOG.error("Import non appliqué par board-service (statut {}).", e.status());
    return error(500, INTERNAL);
  }

  /**
   * Défaut imprévu : ni message ni valeur dans le journal, seulement le type et son origine.
   *
   * @param e exception
   * @return réponse
   */
  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<Map<String, String>> unexpected(RuntimeException e) {
    String origin =
        Arrays.stream(e.getStackTrace())
            .filter(f -> f.getClassName().startsWith("com.taskora."))
            .findFirst()
            .map(StackTraceElement::toString)
            .orElse("inconnue");
    LOG.error("Erreur interne : {} ({}).", e.getClass().getName(), origin);
    return error(500, INTERNAL);
  }

  private static ResponseEntity<Map<String, String>> error(int status, String message) {
    return ResponseEntity.status(status).body(Map.of("error", message));
  }
}
