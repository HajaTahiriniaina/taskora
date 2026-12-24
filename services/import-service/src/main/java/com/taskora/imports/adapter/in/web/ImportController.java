package com.taskora.imports.adapter.in.web;

import com.taskora.imports.adapter.in.web.security.AuthenticatedUser;
import com.taskora.imports.adapter.json.ExportJson;
import com.taskora.imports.application.port.in.ImportTrelloExportUseCase;
import com.taskora.imports.domain.model.ImportReport;
import com.taskora.imports.domain.model.ImportValidationException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** {@code POST /api/import/trello} : taille et JSON à l'adaptateur, avant le domaine (I-ADR-3). */
@RestController
public class ImportController {
  static final String MISSING = "Fichier manquant ou trop volumineux (20 Mo max).";
  static final String TOO_BIG = "Fichier trop volumineux (20 Mo max).";
  private static final long MAX_BYTES = 20L * 1024 * 1024;

  private final ImportTrelloExportUseCase useCase;

  /**
   * Crée le contrôleur.
   *
   * @param useCase cas d'utilisation
   */
  public ImportController(ImportTrelloExportUseCase useCase) {
    this.useCase = useCase;
  }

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
      @RequestParam(name = "file", required = false) @Nullable MultipartFile file) {
    if (file == null) {
      throw new ImportValidationException(MISSING);
    }
    if (file.getSize() > MAX_BYTES) {
      throw new ImportValidationException(TOO_BIG);
    }
    Object export;
    try {
      export = ExportJson.decode(file.getBytes());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    ImportTrelloExportUseCase.Outcome outcome = useCase.importExport(me.id(), export);
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("boardId", outcome.boardId());
    body.put("report", report(outcome.report()));
    return ResponseEntity.status(HttpStatus.CREATED).body(body);
  }

  /** Clés dans l'ordre de Symfony (Jackson trierait les composants d'un record). */
  private static Map<String, Object> report(ImportReport r) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("lists", r.lists());
    out.put("cards", r.cards());
    out.put("labels", r.labels());
    out.put("comments", r.comments());
    out.put("history", r.history());
    out.put("commentsInTrello", r.commentsInTrello());
    out.put("attachments", r.attachments());
    out.put("files", r.files());
    out.put("filesBytes", r.filesBytes());
    out.put("filesMalicious", r.filesMalicious());
    out.put("cardLinks", r.cardLinks());
    out.put("assignments", r.assignments());
    out.put("archivedLists", r.archivedLists());
    out.put("skippedArchivedLists", r.skippedArchivedLists());
    out.put("archivedCards", r.archivedCards());
    out.put("skippedArchivedCards", r.skippedArchivedCards());
    out.put("membersMatched", r.membersMatched());
    out.put("membersUnmatched", r.membersUnmatched());
    out.put("nextCardNumber", r.nextCardNumber());
    return out;
  }
}
