package com.taskora.imports.adapter.in.web;

import com.taskora.imports.application.port.in.CheckTrelloCredentialsUseCase;
import com.taskora.imports.domain.client.TrelloAccount;
import com.taskora.imports.domain.trello.PhpString;
import java.util.LinkedHashMap;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/import/trello/check}. */
@RestController
public class TrelloCheckController {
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
   * @param body corps JSON (ApiController::body : objet ou vide)
   * @return 200 {@code {fullName, username}}
   */
  @PostMapping("/api/import/trello/check")
  public ResponseEntity<Map<String, String>> check(
      @RequestBody(required = false) byte @Nullable [] body) {
    Object decoded = body == null || body.length == 0 ? Map.of() : JsonBody.decode(body);
    Map<?, ?> fields = decoded instanceof Map<?, ?> map ? map : Map.of();
    TrelloAccount account = useCase.check(field(fields, "key"), field(fields, "token"));
    Map<String, String> out = new LinkedHashMap<>();
    out.put("fullName", account.fullName());
    out.put("username", account.username());
    return ResponseEntity.ok(out);
  }

  /** {@code trim((string) ($data[$name] ?? ''))} ; une valeur non textuelle est mal formée. */
  private static String field(Map<?, ?> fields, String name) {
    return fields.get(name) instanceof String text ? PhpString.trim(text) : "";
  }
}
