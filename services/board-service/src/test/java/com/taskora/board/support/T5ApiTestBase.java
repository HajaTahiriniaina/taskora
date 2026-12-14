package com.taskora.board.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

/**
 * Base des tests de la tranche T5 : {@link ApiTestBase} (base MariaDB, jeu de référence, horloge
 * {@link Fixture#NOW}, Symfony simulé, validation des réponses par le contrat) puis le jeu {@code
 * fixtures/board-t5.sql} ({@link T5Fixture}). {@code board.purge.enabled} est faux et le relais de
 * l'outbox arrêté (propriétés de {@link ApiTestBase}) : les tests pilotent la livraison à la main.
 */
public abstract class T5ApiTestBase extends ApiTestBase {
  /** Appels REST des routes de T5. */
  protected final T5Requests t5 = new T5Requests(this);

  @BeforeEach
  void loadT5Data() {
    T5Fixture.load();
    BoardDatabase.rootExecute("DELETE FROM board.scheduler_lock");
  }

  // ------------------------------------------------------------------ existence

  protected static boolean exists(String table, long id) {
    return count("SELECT COUNT(*) FROM taskora.`" + table + "` WHERE id = ?", id) > 0;
  }

  protected static boolean cardExists(int id) {
    return exists("card", id);
  }

  protected static long cardsOf(int boardId) {
    return count("SELECT COUNT(*) FROM taskora.card WHERE board_id = ?", boardId);
  }

  // ------------------------------------------------------------------ outbox

  /** Messages {@code StorageKeysReleased} (destination {@code symfony-storage}). */
  protected static List<Map<String, Object>> storageMessages() {
    return outbox("symfony-storage");
  }

  /** Événements de domaine ({@code HELD}) d'un type. */
  protected static List<Map<String, Object>> heldEvents(String type) {
    return outbox().stream()
        .filter(m -> type.equals(m.get("type")) && "HELD".equals(m.get("status")))
        .toList();
  }

  /** Charge JSON d'une ligne d'outbox. */
  protected static JsonNode payload(Map<String, Object> message) {
    return json(String.valueOf(message.get("payload")));
  }

  /** Clés de tous les messages {@code symfony-storage}, dans l'ordre d'écriture. */
  protected static List<String> storageKeys() {
    List<String> keys = new ArrayList<>();
    for (Map<String, Object> m : storageMessages()) {
      payload(m).get("keys").forEach(k -> keys.add(k.asText()));
    }
    return keys;
  }
}
