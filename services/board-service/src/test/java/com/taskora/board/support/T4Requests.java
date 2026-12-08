package com.taskora.board.support;

import io.restassured.response.Response;

/**
 * Appels REST Assured des 2 routes de la tranche T4 ({@code addComment}, {@code deleteComment}).
 * Chaque réponse passe par le filtre {@code OpenApiValidationFilter} de {@link
 * ApiTestBase#api(String)} : toute réponse non conforme à board-service.yaml fait échouer le test.
 * Jeton nul = requête anonyme ; identifiants en {@code Object} pour envoyer {@code "abc"}, {@code
 * 0}, {@code -1} (E12).
 */
public final class T4Requests {
  private final ApiTestBase base;

  public T4Requests(ApiTestBase base) {
    this.base = base;
  }

  /** Chemins des routes T4 (relatifs à l'hôte, avec {@code /api}). */
  public static final class Paths {
    private Paths() {}

    public static String comments(Object cardId) {
      return "/api/cards/" + cardId + "/comments";
    }

    public static String comment(Object commentId) {
      return "/api/comments/" + commentId;
    }
  }

  /** {@code POST /api/cards/{id}/comments} ; corps brut ({@code null} : aucun corps). */
  public Response addComment(String token, Object cardId, String body) {
    return base.post(token, Paths.comments(cardId), body);
  }

  /** {@code POST} avec {@code {"content": <s>}}. */
  public Response comment(String token, Object cardId, String content) {
    return addComment(token, cardId, "{\"content\":" + Json.write(content) + "}");
  }

  /** {@code DELETE /api/comments/{id}}. */
  public Response deleteComment(String token, Object commentId) {
    return base.delete(token, Paths.comment(commentId));
  }
}
