package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.ActivityPageRequest;
import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.GetCardActivityQuery;
import com.taskora.board.application.port.in.ToggleAssigneeUseCase;
import com.taskora.board.application.port.in.UpdateCardUseCase;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Modification d'une carte, assignation et historique (board-service.yaml, T2 : {@code updateCard},
 * {@code toggleAssignee}, {@code getCardActivity}). Le corps n'est pas analysé ici : les octets
 * sont passés au cas d'utilisation, qui contrôle l'accès d'abord (B-ADR-3 point 3).
 */
@RestController
@RequestMapping("/api/cards")
public class CardEditController {
  private final UpdateCardUseCase updateCard;
  private final ToggleAssigneeUseCase toggleAssignee;
  private final GetCardActivityQuery cardActivity;

  public CardEditController(
      UpdateCardUseCase updateCard,
      ToggleAssigneeUseCase toggleAssignee,
      GetCardActivityQuery cardActivity) {
    this.updateCard = updateCard;
    this.toggleAssignee = toggleAssignee;
    this.cardActivity = cardActivity;
  }

  @PatchMapping("/{id}")
  public Map<String, @Nullable Object> update(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    return CardJsonViews.detail(
        updateCard.update(me.id(), PathIdConverter.card(id), RawJsonBody.of(body).bytes()));
  }

  @PostMapping("/{id}/assignees")
  public Map<String, @Nullable Object> toggleAssignee(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      @RequestBody(required = false) byte @Nullable [] body) {
    return CardJsonViews.detail(
        toggleAssignee.toggle(me.id(), PathIdConverter.card(id), RawJsonBody.of(body).bytes()));
  }

  @GetMapping("/{id}/activity")
  public Map<String, @Nullable Object> activity(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      HttpServletRequest request) {
    return ActivityJsonViews.page(
        cardActivity.page(me.id(), PathIdConverter.card(id), () -> pageRequest(request)));
  }

  /** {@code getInt('limit', 30)} et {@code getInt('before')} : entiers stricts, sinon 400. */
  private static ActivityPageRequest pageRequest(HttpServletRequest request) {
    QueryParams params = QueryParams.ofArrays(request.getParameterMap());
    return new ActivityPageRequest(
        params.integer("limit", ActivityPageRequest.DEFAULT_LIMIT), params.integer("before", 0));
  }
}
