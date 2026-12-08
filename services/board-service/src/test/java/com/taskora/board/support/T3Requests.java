package com.taskora.board.support;

import io.restassured.response.Response;

/**
 * Appels REST Assured des 10 routes de la tranche T3. Chaque réponse passe par le filtre {@code
 * OpenApiValidationFilter} de {@link ApiTestBase#api(String)} : toute réponse non conforme à
 * board-service.yaml fait échouer le test. Jeton nul = requête anonyme ; identifiants en {@code
 * Object} pour envoyer {@code "abc"}, {@code 0}, {@code -1} ou {@code 99999999999} (E12).
 */
public final class T3Requests {
  private final ApiTestBase base;

  public T3Requests(ApiTestBase base) {
    this.base = base;
  }

  /** Chemins des routes T3 (relatifs à l'hôte, avec {@code /api}). */
  public static final class Paths {
    private Paths() {}

    public static String labels(Object boardId) {
      return "/api/boards/" + boardId + "/labels";
    }

    public static String label(Object labelId) {
      return "/api/labels/" + labelId;
    }

    public static String customFields(Object boardId) {
      return "/api/boards/" + boardId + "/custom-fields";
    }

    public static String customField(Object fieldId) {
      return "/api/custom-fields/" + fieldId;
    }

    public static String customValue(Object cardId, Object fieldId) {
      return "/api/cards/" + cardId + "/custom-fields/" + fieldId;
    }

    public static String checklist(Object cardId) {
      return "/api/cards/" + cardId + "/checklist";
    }

    public static String checklistItem(Object itemId) {
      return "/api/checklist/" + itemId;
    }
  }

  // ------------------------------------------------------------------ étiquettes

  public Response createLabel(String token, Object boardId, String body) {
    return base.post(token, Paths.labels(boardId), body);
  }

  public Response updateLabel(String token, Object labelId, String body) {
    return base.patch(token, Paths.label(labelId), body);
  }

  public Response deleteLabel(String token, Object labelId) {
    return base.delete(token, Paths.label(labelId));
  }

  // ------------------------------------------------------------------ champs

  public Response createField(String token, Object boardId, String body) {
    return base.post(token, Paths.customFields(boardId), body);
  }

  public Response updateField(String token, Object fieldId, String body) {
    return base.patch(token, Paths.customField(fieldId), body);
  }

  public Response deleteField(String token, Object fieldId) {
    return base.delete(token, Paths.customField(fieldId));
  }

  /** {@code PUT} d'une valeur ; corps brut ({@code null} : aucun corps). */
  public Response setValue(String token, Object cardId, Object fieldId, String body) {
    return base.send("PUT", token, Paths.customValue(cardId, fieldId), body);
  }

  /** {@code PUT} avec {@code {"value": <raw>}} ({@code raw} = texte JSON de la valeur). */
  public Response setRawValue(String token, Object cardId, Object fieldId, String raw) {
    return setValue(token, cardId, fieldId, "{\"value\":" + raw + "}");
  }

  // ------------------------------------------------------------------ checklist

  public Response addItem(String token, Object cardId, String body) {
    return base.post(token, Paths.checklist(cardId), body);
  }

  public Response updateItem(String token, Object itemId, String body) {
    return base.patch(token, Paths.checklistItem(itemId), body);
  }

  public Response deleteItem(String token, Object itemId) {
    return base.delete(token, Paths.checklistItem(itemId));
  }
}
