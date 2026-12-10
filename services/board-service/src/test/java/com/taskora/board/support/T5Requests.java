package com.taskora.board.support;

import io.restassured.response.Response;

/**
 * Appels REST Assured des 3 routes de la tranche T5 ({@code purgeTrashedCard}, {@code
 * purgeTrashedList}, {@code purgeTrashedBoard}). Chaque réponse passe par le filtre {@code
 * OpenApiValidationFilter} : toute réponse non conforme à board-service.yaml fait échouer le test.
 * Jeton nul = requête anonyme ; identifiants en {@code Object} pour envoyer {@code "abc"}, {@code
 * 0}, {@code -1} (E12).
 */
public final class T5Requests {
  private final ApiTestBase base;

  public T5Requests(ApiTestBase base) {
    this.base = base;
  }

  /** Chemins des routes T5. */
  public static final class Paths {
    private Paths() {}

    public static String card(Object id) {
      return "/api/trash/cards/" + id;
    }

    public static String list(Object id) {
      return "/api/trash/lists/" + id;
    }

    public static String board(Object id) {
      return "/api/trash/boards/" + id;
    }
  }

  /** {@code DELETE /api/trash/cards/{id}}. */
  public Response purgeCard(String token, Object id) {
    return base.delete(token, Paths.card(id));
  }

  /** {@code DELETE /api/trash/lists/{id}}. */
  public Response purgeList(String token, Object id) {
    return base.delete(token, Paths.list(id));
  }

  /** {@code DELETE /api/trash/boards/{id}}. */
  public Response purgeBoard(String token, Object id) {
    return base.delete(token, Paths.board(id));
  }
}
