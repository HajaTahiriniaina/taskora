package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.GetCardQuery;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lecture d'une carte (board-service.yaml, T2 : {@code getCard}). */
@RestController
@RequestMapping("/api/cards")
public class CardReadController {
  private final GetCardQuery getCard;

  public CardReadController(GetCardQuery getCard) {
    this.getCard = getCard;
  }

  @GetMapping("/{id}")
  public Map<String, @Nullable Object> get(
      @AuthenticationPrincipal AuthenticatedUser me, @PathVariable("id") String id) {
    return CardJsonViews.detail(getCard.getCard(me.id(), PathIdConverter.card(id)));
  }
}
