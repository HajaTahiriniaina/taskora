package com.taskora.imports.adapter.in.web;

import com.taskora.imports.adapter.json.ExportJson;
import com.taskora.imports.application.port.in.CheckTrelloCredentialsUseCase;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.model.ImportValidationException;
import com.taskora.imports.domain.trello.PhpString;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/import/trello/check}. */
@RestController
public class TrelloCheckController {
  private static final int MAX_BODY = 64 * 1024;

  private final CheckTrelloCredentialsUseCase useCase;

  /**
   * Crée le contrôleur.
   *
   * @param useCase cas d'utilisation
   */
  public TrelloCheckController(CheckTrelloCredentialsUseCase useCase) {
    this.useCase = useCase;
  }

  /**
   * Vérifie une clé et un jeton.
   *
   * @param request corps JSON (ApiController::body : objet ou vide)
   * @return 200 {@code {fullName, username}}
   */
  @PostMapping("/api/import/trello/check")
  public ResponseEntity<Map<String, String>> check(InputStream request) {
    Map<?, ?> fields = fields(request);
    TrelloAccount account = useCase.check(field(fields, "key"), field(fields, "token"));
    Map<String, String> out = new LinkedHashMap<>();
    out.put("fullName", account.fullName());
    out.put("username", account.username());
    return ResponseEntity.ok(out);
  }

  /** Champs du corps JSON, un objet ou rien (ApiController::body). */
  static Map<?, ?> fields(InputStream request) {
    byte[] body = read(request);
    Object decoded = body.length == 0 ? Map.of() : ExportJson.decode(body);
    return decoded instanceof Map<?, ?> map ? map : Map.of();
  }

  /** Au plus 64 Kio sont lus (I-ADR-11). */
  private static byte[] read(InputStream request) {
    try {
      byte[] body = request.readNBytes(MAX_BODY + 1);
      if (body.length > MAX_BODY) {
        throw new ImportValidationException("JSON invalide.");
      }
      return body;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** {@code trim((string) ($data[$name] ?? ''))} ; une valeur non textuelle est mal formée. */
  static String field(Map<?, ?> fields, String name) {
    return fields.get(name) instanceof String text ? PhpString.trim(text) : "";
  }
}
