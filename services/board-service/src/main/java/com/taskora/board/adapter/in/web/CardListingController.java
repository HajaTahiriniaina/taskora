package com.taskora.board.adapter.in.web;

import com.taskora.board.application.port.in.AuthenticatedUser;
import com.taskora.board.application.port.in.BoardCardsRequest;
import com.taskora.board.application.port.in.CardPageRequest;
import com.taskora.board.application.port.in.ListBoardCardsQuery;
import com.taskora.board.application.port.in.ListCardsQuery;
import com.taskora.board.domain.model.CardFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pages de cartes ouvertes (board-service.yaml, T2 : {@code listCards}, {@code listBoardCards}).
 * Les paramètres de requête ne sont analysés qu'<b>après</b> la politique d'accès, dans le cas
 * d'utilisation ({@code Supplier}) : un étranger reçoit le 404 d'une ressource inexistante, jamais
 * un message de validation.
 */
@RestController
@RequestMapping("/api")
public class CardListingController {
  private static final int DEFAULT_LIMIT = 30;
  private static final int MAX_LIMIT = 200;

  private final ListCardsQuery listCards;
  private final ListBoardCardsQuery listBoardCards;

  public CardListingController(ListCardsQuery listCards, ListBoardCardsQuery listBoardCards) {
    this.listCards = listCards;
    this.listBoardCards = listBoardCards;
  }

  @GetMapping("/lists/{id}/cards")
  public Map<String, @Nullable Object> listCards(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      HttpServletRequest request) {
    return ReadJsonViews.page(
        listCards.listCards(
            me.id(),
            PathIdConverter.list(id),
            () -> {
              QueryParams params = RequestQuery.of(request);
              CardFilter filter = CardFilter.parse(params.raw());
              long offset = Math.max(0L, params.integer("offset", 0L));
              return new CardPageRequest(offset, limit(params), filter);
            }));
  }

  @GetMapping("/boards/{id}/cards")
  public Map<String, @Nullable Object> boardCards(
      @AuthenticationPrincipal AuthenticatedUser me,
      @PathVariable("id") String id,
      HttpServletRequest request) {
    return ReadJsonViews.pages(
        listBoardCards.listBoardCards(
            me.id(),
            PathIdConverter.board(id),
            () -> {
              QueryParams params = RequestQuery.of(request);
              CardFilter filter = CardFilter.parse(params.raw());
              // le décalage n'a pas d'effet ici (première page de chaque liste), mais un offset
              // mal formé reste un paramètre invalide
              params.integer("offset", 0L);
              int limit = limit(params);
              String lists = params.single("lists").orElse("");
              return new BoardCardsRequest(CardFilter.intList(lists), limit, filter);
            }));
  }

  /** {@code max(1, min(200, limit))}, 30 par défaut. */
  private static int limit(QueryParams params) {
    long limit = params.integer("limit", DEFAULT_LIMIT);
    return (int) Math.max(1L, Math.min(MAX_LIMIT, limit));
  }
}
