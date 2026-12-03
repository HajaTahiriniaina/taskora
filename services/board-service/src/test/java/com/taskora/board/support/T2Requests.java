package com.taskora.board.support;

import io.restassured.response.Response;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Appels REST Assured des routes de la tranche T2. Chaque réponse passe par le filtre {@code
 * OpenApiValidationFilter} de {@link ApiTestBase#api(String)} : toute réponse non conforme à
 * board-service.yaml fait échouer le test. Le jeton nul = requête anonyme. Les identifiants sont
 * des {@code Object} pour pouvoir envoyer {@code "abc"}, {@code 0}, {@code -1} ou {@code
 * 99999999999} (SC-CARD-031).
 *
 * <p>Les chemins ({@link Paths}) servent aussi aux appels bruts des tests de concurrence ({@code
 * ApiTestBase#raw}, sans validation de contrat).
 */
public final class T2Requests {
  private final ApiTestBase base;

  public T2Requests(ApiTestBase base) {
    this.base = base;
  }

  /** Chemins des routes T2 (relatifs à l'hôte, avec {@code /api}). */
  public static final class Paths {
    private Paths() {}

    public static String lists(Object boardId) {
      return "/api/boards/" + boardId + "/lists";
    }

    public static String reorderLists(Object boardId) {
      return "/api/boards/" + boardId + "/lists/reorder";
    }

    public static String list(Object listId) {
      return "/api/lists/" + listId;
    }

    public static String archiveList(Object listId) {
      return "/api/lists/" + listId + "/archive";
    }

    public static String restoreArchivedList(Object listId) {
      return "/api/lists/" + listId + "/restore";
    }

    public static String listCards(Object listId) {
      return "/api/lists/" + listId + "/cards";
    }

    public static String boardCards(Object boardId) {
      return "/api/boards/" + boardId + "/cards";
    }

    public static String card(Object cardId) {
      return "/api/cards/" + cardId;
    }

    public static String moveCard(Object cardId) {
      return "/api/cards/" + cardId + "/move";
    }

    public static String archiveCard(Object cardId) {
      return "/api/cards/" + cardId + "/archive";
    }

    public static String restoreArchivedCard(Object cardId) {
      return "/api/cards/" + cardId + "/restore";
    }

    public static String assignees(Object cardId) {
      return "/api/cards/" + cardId + "/assignees";
    }

    public static String activity(Object cardId) {
      return "/api/cards/" + cardId + "/activity";
    }

    public static String archivedCards(Object boardId) {
      return "/api/boards/" + boardId + "/archived";
    }

    public static String archivedLists(Object boardId) {
      return "/api/boards/" + boardId + "/archived-lists";
    }

    public static String trash(Object boardId) {
      return "/api/boards/" + boardId + "/trash";
    }

    public static String restoreTrashedCard(Object cardId) {
      return "/api/trash/cards/" + cardId + "/restore";
    }

    public static String restoreTrashedList(Object listId) {
      return "/api/trash/lists/" + listId + "/restore";
    }
  }

  // ------------------------------------------------------------------ corps

  /** Corps JSON à partir de paires nom, valeur (ordre conservé). */
  public static String body(Object... pairs) {
    if (pairs.length % 2 != 0) {
      throw new IllegalArgumentException("paires nom, valeur attendues");
    }
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      m.put(String.valueOf(pairs[i]), pairs[i + 1]);
    }
    return Json.write(m);
  }

  /**
   * Chaîne de requête encodée en pourcentage ({@code cf[1]} devient {@code cf%5B1%5D}, l'espace
   * {@code %20}), vide si aucun paramètre. Les clés et valeurs sont envoyées telles quelles après
   * encodage : l'injection est testée par le contenu, jamais par un encodage cassé.
   */
  public static String query(Map<String, String> params) {
    if (params == null || params.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder("?");
    boolean first = true;
    for (Map.Entry<String, String> e : params.entrySet()) {
      if (!first) {
        sb.append('&');
      }
      first = false;
      sb.append(encode(e.getKey())).append('=').append(encode(e.getValue()));
    }
    return sb.toString();
  }

  /** Paramètres dans l'ordre : {@code params("q", "paiement", "limit", "10")}. */
  public static Map<String, String> params(String... pairs) {
    if (pairs.length % 2 != 0) {
      throw new IllegalArgumentException("paires nom, valeur attendues");
    }
    Map<String, String> m = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) {
      m.put(pairs[i], pairs[i + 1]);
    }
    return m;
  }

  private static String encode(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  // ------------------------------------------------------------------ listes

  public Response createList(String token, Object boardId, String body) {
    return base.post(token, Paths.lists(boardId), body);
  }

  public Response reorderLists(String token, Object boardId, String body) {
    return base.post(token, Paths.reorderLists(boardId), body);
  }

  /** {@code {"ids":[…]}}. */
  public Response reorderLists(String token, Object boardId, List<Integer> ids) {
    return reorderLists(token, boardId, body("ids", ids));
  }

  public Response updateList(String token, Object listId, String body) {
    return base.patch(token, Paths.list(listId), body);
  }

  public Response trashList(String token, Object listId) {
    return base.delete(token, Paths.list(listId));
  }

  public Response archiveList(String token, Object listId) {
    return base.post(token, Paths.archiveList(listId), null);
  }

  public Response restoreArchivedList(String token, Object listId) {
    return base.post(token, Paths.restoreArchivedList(listId), null);
  }

  // ------------------------------------------------------------------ cartes

  public Response listCards(String token, Object listId, Map<String, String> query) {
    return base.get(token, Paths.listCards(listId) + query(query));
  }

  public Response listCards(String token, Object listId) {
    return listCards(token, listId, Map.of());
  }

  public Response boardCards(String token, Object boardId, Map<String, String> query) {
    return base.get(token, Paths.boardCards(boardId) + query(query));
  }

  public Response createCard(String token, Object listId, String body) {
    return base.post(token, Paths.listCards(listId), body);
  }

  /** {@code {"title":…}}. */
  public Response createCardTitled(String token, Object listId, String title) {
    return createCard(token, listId, body("title", title));
  }

  public Response getCard(String token, Object cardId) {
    return base.get(token, Paths.card(cardId));
  }

  public Response updateCard(String token, Object cardId, String body) {
    return base.patch(token, Paths.card(cardId), body);
  }

  public Response trashCard(String token, Object cardId) {
    return base.delete(token, Paths.card(cardId));
  }

  /** {@code {"listId":…,"position":…}}. */
  public Response moveCard(String token, Object cardId, Object listId, Object position) {
    return base.post(token, Paths.moveCard(cardId), body("listId", listId, "position", position));
  }

  public Response moveCard(String token, Object cardId, String body) {
    return base.post(token, Paths.moveCard(cardId), body);
  }

  public Response archiveCard(String token, Object cardId) {
    return base.post(token, Paths.archiveCard(cardId), null);
  }

  public Response restoreArchivedCard(String token, Object cardId) {
    return base.post(token, Paths.restoreArchivedCard(cardId), null);
  }

  /** {@code {"userId":…}} (bascule assigner ou désassigner). */
  public Response toggleAssignee(String token, Object cardId, Object userId) {
    return base.post(token, Paths.assignees(cardId), body("userId", userId));
  }

  public Response toggleAssignee(String token, Object cardId, String body) {
    return base.post(token, Paths.assignees(cardId), body);
  }

  // ------------------------------------------------------------------ historique, archives,
  // corbeille

  public Response activity(String token, Object cardId, Map<String, String> query) {
    return base.get(token, Paths.activity(cardId) + query(query));
  }

  public Response activity(String token, Object cardId) {
    return activity(token, cardId, Map.of());
  }

  public Response archivedCards(String token, Object boardId, Map<String, String> query) {
    return base.get(token, Paths.archivedCards(boardId) + query(query));
  }

  public Response archivedLists(String token, Object boardId) {
    return base.get(token, Paths.archivedLists(boardId));
  }

  public Response trash(String token, Object boardId) {
    return base.get(token, Paths.trash(boardId));
  }

  public Response restoreTrashedCard(String token, Object cardId) {
    return base.post(token, Paths.restoreTrashedCard(cardId), null);
  }

  public Response restoreTrashedList(String token, Object listId) {
    return base.post(token, Paths.restoreTrashedList(listId), null);
  }
}
