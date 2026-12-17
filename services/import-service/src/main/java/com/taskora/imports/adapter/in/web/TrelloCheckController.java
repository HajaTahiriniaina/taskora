package com.taskora.imports.adapter.in.web;

import com.taskora.imports.application.port.in.CheckTrelloCredentialsUseCase;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/import/trello/check}. */
@RestController
public class TrelloCheckController {
  /**
   * Crée le contrôleur.
   *
   * @param useCase cas d'utilisation
   */
  public TrelloCheckController(CheckTrelloCredentialsUseCase useCase) {}

  /**
   * Vérifie une clé et un jeton.
   *
   * @param body corps JSON (ApiController::body : objet ou vide)
   * @return 200 {@code {fullName, username}}
   */
  @PostMapping("/api/import/trello/check")
  public ResponseEntity<Map<String, String>> check(@RequestBody(required = false) Map<String, Object> body) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
