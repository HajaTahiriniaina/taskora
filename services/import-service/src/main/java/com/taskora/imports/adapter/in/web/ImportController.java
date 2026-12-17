package com.taskora.imports.adapter.in.web;

import com.taskora.imports.adapter.in.web.security.AuthenticatedUser;
import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** {@code POST /api/import/trello} : taille et JSON à l'adaptateur, avant le domaine (I-ADR-3). */
@RestController
public class ImportController {
  /**
   * Crée le contrôleur.
   *
   * @param useCase cas d'utilisation
   */
  public ImportController(ImportTrelloExportUseCase useCase) {}

  /**
   * Importe un export.
   *
   * @param me importateur
   * @param file champ {@code file}
   * @return 201 {@code {boardId, report}}
   */
  @PostMapping("/api/import/trello")
  public ResponseEntity<Map<String, Object>> importTrello(
      @AuthenticationPrincipal AuthenticatedUser me,
      @RequestParam(name = "file", required = false) MultipartFile file) {
    throw new UnsupportedOperationException("squelette T0 : à implémenter par BackCodeur");
  }
}
