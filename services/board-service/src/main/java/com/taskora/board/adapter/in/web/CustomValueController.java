package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.CardDetailView;
import com.taskora.board.application.port.in.SetCustomValueUseCase;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Valeur d'un champ personnalisé sur une carte (board-service.yaml, T3 ; B-ADR-15 point 1). Seuls
 * les octets du corps sont lus ; les identifiants de chemin sont convertis en premier, carte puis
 * champ (E12).
 */
@RestController
public class CustomValueController {
  private final SetCustomValueUseCase values;

  public CustomValueController(SetCustomValueUseCase values) {
    this.values = values;
  }

  @PutMapping("/api/cards/{id}/custom-fields/{fieldId}")
  public Map<String, @Nullable Object> setValue(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @PathVariable("fieldId") String fieldId,
      @RequestBody(required = false) byte @Nullable [] body) {
    var card = PathIdConverter.card(id);
    var field = PathIdConverter.customField(fieldId);
    CardDetailView detail = values.set(me.id(), card, field, RawJsonBody.of(body).bytes());
    return CardJsonViews.detail(detail);
  }
}
