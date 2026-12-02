package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Aides du lot B (fiche, modification, historique, notifications) : constats SQL sur l'historique
 * et les dates, utilisateurs du jeu de référence, écritures « faites par Symfony ». Aucune écriture
 * métier : les tests agissent par l'API.
 */
public final class LotBCards {
  public static final JsonMapper JSON = JsonMapper.builder().build();

  /** Avatar et nom des comptes du jeu de référence. */
  private static final Map<Integer, String[]> USERS =
      Map.of(
          1, new String[] {"Alice Martin", "alice@exemple.test", "#6366f1"},
          2, new String[] {"Bruno Admin", "bruno@exemple.test", "#ef4444"},
          3, new String[] {"Carla Membre", "carla@exemple.test", "#14b8a6"},
          4, new String[] {"Marc Membre", "marc@exemple.test", "#f97316"},
          5, new String[] {"Nadia Externe", "nadia@exemple.test", "#ec4899"},
          6, new String[] {"Dora Libre", "dora@exemple.test", "#eab308"},
          7, new String[] {"Ève Autre", "eve@exemple.test", "#0ea5e9"});

  /**
   * Instant de référence en heure de Paris, au format SQL (Fixture.NOW = 10:00 UTC = 11:00 Paris).
   */
  public static final String NOW_PARIS = "2026-11-27 11:00:00";

  private LotBCards() {}

  public static JsonNode tree(String json) {
    return JSON.readTree(json);
  }

  /** Nom d'un compte du jeu de référence. */
  public static String userName(int id) {
    return USERS.get(id)[0];
  }

  /** {@code UserSummary} attendu pour un compte du jeu de référence. */
  public static JsonNode user(int id) {
    String[] u = USERS.get(id);
    return JSON.readTree(
        "{\"id\":%d,\"name\":\"%s\",\"email\":\"%s\",\"avatarColor\":\"%s\"}"
            .formatted(id, u[0], u[1], u[2]));
  }

  /** Acteur d'une entrée dont le compte a été supprimé. */
  public static JsonNode deletedActor() {
    return JSON.readTree(
        "{\"id\":0,\"name\":\"Utilisateur supprimé\",\"email\":\"\",\"avatarColor\":\"#94a3b8\"}");
  }

  /** Acteur externe (import Trello). */
  public static JsonNode externalActor(String name) {
    return JSON.readTree(
        "{\"id\":0,\"name\":\"%s\",\"email\":\"\",\"avatarColor\":\"#94a3b8\",\"external\":true}"
            .formatted(name));
  }

  /** Valeurs entières d'un champ {@code id} d'un tableau JSON d'objets. */
  public static List<Integer> idsOf(JsonNode array) {
    List<Integer> out = new ArrayList<>();
    array.forEach(n -> out.add(n.get("id").asInt()));
    return out;
  }

  public static List<Integer> ints(JsonNode array) {
    List<Integer> out = new ArrayList<>();
    array.forEach(n -> out.add(n.asInt()));
    return out;
  }

  // ------------------------------------------------------------------ historique (SQL)

  /** Plus grand id d'historique (0 si aucun) : sert de borne « avant la requête ». */
  public static long lastActivityId() {
    return BoardDatabase.count("SELECT COALESCE(MAX(id), 0) FROM taskora.activity");
  }

  /**
   * Entrées de la carte écrites après {@code afterId}, de la plus ancienne à la plus récente (id).
   */
  public static List<Map<String, Object>> activitiesSince(long afterId, int cardId) {
    return BoardDatabase.query(
        "SELECT id, type, data, actor_id, external_actor,"
            + " DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS created"
            + " FROM taskora.activity WHERE card_id = ? AND id > ? ORDER BY id",
        cardId, afterId);
  }

  public static List<String> typesSince(long afterId, int cardId) {
    return activitiesSince(afterId, cardId).stream().map(a -> (String) a.get("type")).toList();
  }

  /**
   * Une entrée écrite par board-service : type, data en octets exacts, acteur, instant de Paris.
   */
  public static void assertEntry(
      Map<String, Object> row, String type, String rawData, int actorId, String createdParis) {
    assertThat(row.get("type")).as("type").isEqualTo(type);
    assertThat((String) row.get("data")).as("data brut de %s", type).isEqualTo(rawData);
    assertThat(((Number) row.get("actor_id")).intValue()).as("acteur").isEqualTo(actorId);
    assertThat(row.get("external_actor")).as("acteur externe").isNull();
    assertThat((String) row.get("created"))
        .as("created_at (heure de Paris)")
        .isEqualTo(createdParis);
  }

  /** Une entrée écrite par board-service à l'instant de l'horloge de test. */
  public static void assertEntry(
      Map<String, Object> row, String type, String rawData, int actorId) {
    assertEntry(row, type, rawData, actorId, NOW_PARIS);
  }

  // ------------------------------------------------------------------ colonnes brutes

  /** {@code card.due_date} brute (heure murale), ou {@code null}. */
  public static String dueRaw(int cardId) {
    return BoardDatabase.scalar(
        "SELECT DATE_FORMAT(due_date, '%Y-%m-%d %H:%i:%s') FROM taskora.card WHERE id = ?", cardId);
  }

  public static String descriptionRaw(int cardId) {
    return BoardDatabase.scalar("SELECT description FROM taskora.card WHERE id = ?", cardId);
  }

  public static String titleRaw(int cardId) {
    return BoardDatabase.scalar("SELECT title FROM taskora.card WHERE id = ?", cardId);
  }

  public static List<Integer> assigneeIds(int cardId) {
    List<Integer> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT user_id FROM taskora.card_assignee WHERE card_id = ? ORDER BY user_id",
            cardId)) {
      out.add(((Number) r.get("user_id")).intValue());
    }
    return out;
  }

  public static List<Integer> labelIds(int cardId) {
    List<Integer> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT label_id FROM taskora.card_label WHERE card_id = ? ORDER BY label_id",
            cardId)) {
      out.add(((Number) r.get("label_id")).intValue());
    }
    return out;
  }

  // ------------------------------------------------------------------ écritures « de Symfony »

  /**
   * Pièce jointe ajoutée par Symfony (hors board-service) : même colonnes que {@code
   * UploadController}, instant en heure de Paris.
   */
  public static void insertAttachmentLikeSymfony(
      int id,
      int cardId,
      String name,
      String storageKey,
      String mime,
      int size,
      String createdParis) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.attachment (id, name, storage_key, mime_type, size, created_at, card_id,"
            + " uploader_id, comment_id, thumb_key, preview_key)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, 1, NULL, NULL, NULL)",
        id,
        name,
        storageKey,
        mime,
        size,
        createdParis,
        cardId);
  }

  /**
   * Entrée d'historique écrite par Symfony ({@code ActivityLogger}), {@code data} en octets de PHP.
   */
  public static void insertActivityLikeSymfony(
      int id, int cardId, String type, String rawData, int actorId, String createdParis) {
    BoardDatabase.rootExecute(
        "INSERT INTO taskora.activity (id, external_actor, type, data, created_at, card_id, actor_id)"
            + " VALUES (?, NULL, ?, ?, ?, ?, ?)",
        id,
        type,
        rawData,
        createdParis,
        cardId,
        actorId);
  }
}
