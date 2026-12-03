package com.taskora.board.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lectures SQL (compte root, hors API) pour contrôler l'état après une opération de T2 : positions,
 * numéros, historique, outbox. Aucune écriture ; les tests ne passent jamais par ces aides pour
 * agir, seulement pour constater.
 */
public final class T2Sql {
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private T2Sql() {}

  // ------------------------------------------------------------------ positions

  /** Ids des cartes ouvertes d'une liste dans l'ordre de lecture (position, id). */
  public static List<Integer> openCardIds(int listId) {
    return ints(
        "SELECT id FROM taskora.card WHERE list_id = ? AND archived_at IS NULL AND deleted_at IS NULL"
            + " ORDER BY position, id",
        listId);
  }

  /** Positions des cartes ouvertes d'une liste, dans l'ordre (position, id). */
  public static List<Integer> openPositions(int listId) {
    return ints(
        "SELECT position FROM taskora.card WHERE list_id = ? AND archived_at IS NULL AND deleted_at"
            + " IS NULL ORDER BY position, id",
        listId);
  }

  /** Vrai si les positions ouvertes de la liste valent exactement 0..n-1 (V1 pour cette liste). */
  public static boolean openPositionsContiguous(int listId) {
    List<Integer> positions = openPositions(listId);
    for (int i = 0; i < positions.size(); i++) {
      if (positions.get(i) != i) {
        return false;
      }
    }
    return true;
  }

  /** Listes qui violent V1 (positions ouvertes ≠ 0..n-1) : seule 2204 doit rester violante. */
  public static List<Integer> v1ViolatingLists() {
    return ints(
        "SELECT c.list_id FROM taskora.card c WHERE c.archived_at IS NULL AND c.deleted_at IS NULL"
            + " GROUP BY c.list_id HAVING MIN(c.position) <> 0 OR MAX(c.position) <> COUNT(*) - 1"
            + " OR COUNT(DISTINCT c.position) <> COUNT(*) ORDER BY c.list_id");
  }

  public static int cardPosition(int cardId) {
    return (int) BoardDatabase.count("SELECT position FROM taskora.card WHERE id = ?", cardId);
  }

  public static int cardListId(int cardId) {
    return (int) BoardDatabase.count("SELECT list_id FROM taskora.card WHERE id = ?", cardId);
  }

  public static int cardNumber(int cardId) {
    return (int) BoardDatabase.count("SELECT number FROM taskora.card WHERE id = ?", cardId);
  }

  public static int cardSeq(int boardId) {
    return (int) BoardDatabase.count("SELECT card_seq FROM taskora.board WHERE id = ?", boardId);
  }

  /** Numéros des cartes du tableau (toutes, archivées et corbeille comprises), croissants. */
  public static List<Integer> cardNumbers(int boardId) {
    return ints("SELECT number FROM taskora.card WHERE board_id = ? ORDER BY number", boardId);
  }

  /** Position de chaque liste du tableau, par id (toutes les listes). */
  public static Map<Integer, Integer> listPositions(int boardId) {
    Map<Integer, Integer> out = new LinkedHashMap<>();
    for (Map<String, Object> row :
        BoardDatabase.query(
            "SELECT id, position FROM taskora.board_list WHERE board_id = ? ORDER BY id",
            boardId)) {
      out.put(((Number) row.get("id")).intValue(), ((Number) row.get("position")).intValue());
    }
    return out;
  }

  /** Ids des listes ouvertes (ni archivées ni dans la corbeille) dans l'ordre (position, id). */
  public static List<Integer> openListIds(int boardId) {
    return ints(
        "SELECT id FROM taskora.board_list WHERE board_id = ? AND archived_at IS NULL AND deleted_at"
            + " IS NULL ORDER BY position, id",
        boardId);
  }

  // ------------------------------------------------------------------ historique

  /**
   * Lignes d'historique d'une carte, de la plus récente à la plus ancienne (createdAt, id DESC).
   */
  public static List<Map<String, Object>> activities(int cardId) {
    return BoardDatabase.query(
        "SELECT * FROM taskora.activity WHERE card_id = ? ORDER BY created_at DESC, id DESC",
        cardId);
  }

  /** Types d'historique d'une carte, du plus récent au plus ancien. */
  public static List<String> activityTypes(int cardId) {
    List<String> out = new ArrayList<>();
    activities(cardId).forEach(a -> out.add((String) a.get("type")));
    return out;
  }

  /** Ids d'historique d'une carte, du plus récent au plus ancien. */
  public static List<Integer> activityIds(int cardId) {
    List<Integer> out = new ArrayList<>();
    activities(cardId).forEach(a -> out.add(((Number) a.get("id")).intValue()));
    return out;
  }

  public static long activityCount(int cardId) {
    return BoardDatabase.count("SELECT COUNT(*) FROM taskora.activity WHERE card_id = ?", cardId);
  }

  /** Nombre total d'entrées d'historique (preuve « aucune activité écrite »). */
  public static long activityTotal() {
    return BoardDatabase.count("SELECT COUNT(*) FROM taskora.activity");
  }

  /** Colonne {@code data} brute d'une entrée (octets exacts, R5). */
  public static String activityData(int activityId) {
    return BoardDatabase.scalar("SELECT data FROM taskora.activity WHERE id = ?", activityId);
  }

  // ------------------------------------------------------------------ outbox

  /** Charges utiles (JSON) des messages d'outbox d'un type, par ordre d'id. */
  public static List<JsonNode> outboxPayloads(String type) {
    List<JsonNode> out = new ArrayList<>();
    for (Map<String, Object> row :
        BoardDatabase.query(
            "SELECT payload FROM board.outbox_message WHERE type = ? ORDER BY id", type)) {
      out.add(JSON.readTree(String.valueOf(row.get("payload"))));
    }
    return out;
  }

  /** Charges utiles des messages d'une destination ({@code symfony-notifications}…). */
  public static List<JsonNode> outboxPayloadsFor(String destination) {
    List<JsonNode> out = new ArrayList<>();
    for (Map<String, Object> row :
        BoardDatabase.query(
            "SELECT payload FROM board.outbox_message WHERE destination = ? ORDER BY id",
            destination)) {
      out.add(JSON.readTree(String.valueOf(row.get("payload"))));
    }
    return out;
  }

  /** Nombre de messages d'outbox (0 attendu pour toute requête refusée ou sans effet). */
  public static long outboxCount() {
    return BoardDatabase.outboxCount();
  }

  // ------------------------------------------------------------------ interne

  private static List<Integer> ints(String sql, Object... args) {
    List<Integer> out = new ArrayList<>();
    for (Map<String, Object> row : BoardDatabase.query(sql, args)) {
      out.add(((Number) row.values().iterator().next()).intValue());
    }
    return out;
  }
}
