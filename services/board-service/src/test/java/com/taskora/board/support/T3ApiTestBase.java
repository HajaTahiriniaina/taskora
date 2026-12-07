package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/**
 * Base des tests de la tranche T3 : {@link T2ApiTestBase} (jeu de référence, jeu T2, horloge,
 * Symfony simulé, validation des réponses par le contrat) puis le jeu {@code fixtures/board-t3.sql}
 * ({@link T3Fixture}). Les {@code @BeforeEach} des classes parentes s'exécutent avant celui-ci.
 */
public abstract class T3ApiTestBase extends T2ApiTestBase {
  /** Appels REST des routes de T3 (réponses validées contre board-service.yaml). */
  protected final T3Requests t3 = new T3Requests(this);

  @BeforeEach
  void loadT3Data() {
    T3Fixture.load();
  }

  // ------------------------------------------------------------------ lectures SQL

  /** Texte brut de {@code custom_field_value.value} du couple, ou {@code null} sans ligne. */
  protected static String storedValue(int cardId, int fieldId) {
    return BoardDatabase.scalar(
        "SELECT value FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?",
        cardId,
        fieldId);
  }

  /** Nombre de lignes {@code custom_field_value} du couple. */
  protected static long valueRows(int cardId, int fieldId) {
    return BoardDatabase.count(
        "SELECT COUNT(*) FROM taskora.custom_field_value WHERE card_id = ? AND field_id = ?",
        cardId,
        fieldId);
  }

  /** Texte brut de {@code custom_field.options}. */
  protected static String storedOptions(int fieldId) {
    return BoardDatabase.scalar("SELECT options FROM taskora.custom_field WHERE id = ?", fieldId);
  }

  /** Ligne {@code custom_field} (name, type, options, show_on_card, position, board_id). */
  protected static Map<String, Object> fieldRow(int fieldId) {
    List<Map<String, Object>> rows =
        BoardDatabase.query(
            "SELECT name, type, options, show_on_card, position, board_id"
                + " FROM taskora.custom_field WHERE id = ?",
            fieldId);
    assertThat(rows).as("champ %d", fieldId).hasSize(1);
    return rows.getFirst();
  }

  /** Ligne {@code label} (name, color, board_id), ou {@code null}. */
  protected static Map<String, Object> labelRow(int labelId) {
    List<Map<String, Object>> rows =
        BoardDatabase.query(
            "SELECT name, color, board_id FROM taskora.label WHERE id = ?", labelId);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /** Éléments de checklist d'une carte : « id:position:done:content », triés par (position, id). */
  protected static List<String> checklistRows(int cardId) {
    List<String> out = new ArrayList<>();
    for (Map<String, Object> r :
        BoardDatabase.query(
            "SELECT id, position, done, content FROM taskora.checklist_item WHERE card_id = ?"
                + " ORDER BY position, id",
            cardId)) {
      out.add(
          r.get("id")
              + ":"
              + r.get("position")
              + ":"
              + (((Number) r.get("done")).intValue() != 0)
              + ":"
              + r.get("content"));
    }
    return out;
  }

  /** Identifiants des éléments d'une réponse (tableau {@code checklist} de la fiche). */
  protected static List<Integer> ids(JsonNode array) {
    List<Integer> out = new ArrayList<>();
    array.forEach(n -> out.add(n.get("id").asInt()));
    return out;
  }

  /** Données d'historique de la carte écrites après {@code afterId} : « type data ». */
  protected static List<String> activityDataSince(long afterId, int cardId) {
    List<String> out = new ArrayList<>();
    LotBCards.activitiesSince(afterId, cardId)
        .forEach(e -> out.add(e.get("type") + " " + e.get("data")));
    return out;
  }

  /** Nombre total d'entrées d'historique. */
  protected static long activityCount() {
    return BoardDatabase.count("SELECT COUNT(*) FROM taskora.activity");
  }

  /** Échappement d'une chaîne JSON (corps de requête). */
  protected static String jsonString(String s) {
    return Json.write(s);
  }
}
