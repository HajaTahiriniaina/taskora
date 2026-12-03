package com.taskora.board.support;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Aides du lot A (listes, positions, numérotation, archives, corbeille) : lecture de réponses,
 * graines SQL pour les tests de concurrence, comptage des {@code UPDATE} et métrique de reprise.
 * Données synthétiques ; aucune écriture hors des graines explicitement demandées.
 */
public final class LotAPositions {
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Pattern UPDATE_CARD =
      Pattern.compile("(?is)^\\s*update\\s+\\S*\\bcard\\b.*");
  private static final Pattern UPDATE_LIST =
      Pattern.compile("(?is)^\\s*update\\s+\\S*\\bboard_list\\b.*");

  /** Liste « A » des tests de concurrence (tableau T2, hors fixture). */
  public static final int LIST_A = 2251;

  /** Liste « B » des tests de concurrence. */
  public static final int LIST_B = 2252;

  private LotAPositions() {}

  // ------------------------------------------------------------------ lecture

  /**
   * Corps JSON d'une réponse dont le statut est d'abord vérifié : un échec indique le statut et le
   * corps reçus (jamais une erreur de lecture d'un corps d'erreur).
   */
  public static JsonNode expect(Response response, int status) {
    assertThat(response.statusCode())
        .as("statut ; corps = %s", response.asString())
        .isEqualTo(status);
    return JSON.readTree(response.asString());
  }

  /** Champs {@code id} d'un tableau JSON, dans l'ordre. */
  public static List<Integer> ids(JsonNode array) {
    List<Integer> out = new ArrayList<>();
    array.forEach(n -> out.add(n.get("id").asInt()));
    return out;
  }

  /** Élément d'un tableau JSON par son {@code id}, ou échec explicite. */
  public static JsonNode byId(JsonNode array, int id) {
    for (JsonNode n : array) {
      if (n.get("id").asInt() == id) {
        return n;
      }
    }
    throw new AssertionError("élément " + id + " absent de " + array);
  }

  // ------------------------------------------------------------------ SQL émis

  /** Nombre d'{@code UPDATE} de la table {@code card} parmi les requêtes comptées. */
  public static long cardUpdates(List<String> statements) {
    return statements.stream().filter(s -> UPDATE_CARD.matcher(s).matches()).count();
  }

  /** Nombre d'{@code UPDATE} de la table {@code board_list} parmi les requêtes comptées. */
  public static long listUpdates(List<String> statements) {
    return statements.stream().filter(s -> UPDATE_LIST.matcher(s).matches()).count();
  }

  // ------------------------------------------------------------------ métrique

  /**
   * Valeur de {@code board_tx_retry_exhausted_total} (compteur Micrometer {@code
   * board.tx.retry.exhausted}) ; 0 tant que le compteur n'a jamais été incrémenté.
   */
  public static double retryExhausted(ApplicationContext context) {
    MeterRegistry registry = context.getBeanProvider(MeterRegistry.class).getIfAvailable();
    if (registry == null) {
      throw new AssertionError("aucun MeterRegistry : la métrique de reprise est invérifiable");
    }
    Counter counter = registry.find("board.tx.retry.exhausted").counter();
    return counter == null ? 0.0 : counter.count();
  }

  // ------------------------------------------------------------------ graines SQL

  /**
   * Deux listes ouvertes du tableau T2 (ids {@link #LIST_A} et {@link #LIST_B}) de 20 cartes
   * ouvertes chacune (ids 8001-8020 et 8021-8040, positions 0 à 19), 6 cartes archivées par liste
   * (ids 8041-8046 et 8047-8052) et 6 cartes dans la corbeille par liste (ids 8053-8058 et
   * 8059-8064), numéros 501 à 664 ; {@code card_seq} du tableau porté à 1000.
   */
  public static void seedTwoLists() {
    List<String> sql = new ArrayList<>();
    sql.add(
        "INSERT INTO taskora.board_list (id, title, position, board_id) VALUES"
            + " (2251, 'Liste A', 8, 2101), (2252, 'Liste B', 9, 2101)");
    StringBuilder open = new StringBuilder();
    StringBuilder archived = new StringBuilder();
    StringBuilder trashed = new StringBuilder();
    int number = 501;
    for (int list = 0; list < 2; list++) {
      int listId = list == 0 ? LIST_A : LIST_B;
      int firstOpen = 8001 + list * 20;
      for (int i = 0; i < 20; i++) {
        open.append(open.isEmpty() ? "" : ",")
            .append(
                "(%d, 'Carte %d', %d, 0, 'none', '2026-11-20 12:00:00', %d, %d, 2101)"
                    .formatted(firstOpen + i, firstOpen + i, i, listId, number++));
      }
      int firstArchived = 8041 + list * 6;
      for (int i = 0; i < 6; i++) {
        archived
            .append(archived.isEmpty() ? "" : ",")
            .append(
                ("(%d, 'Carte %d', -1, 0, 'none', '2026-11-20 12:00:00', %d, %d, 2101,"
                        + " '2026-11-10 08:00:00', NULL, NULL)")
                    .formatted(firstArchived + i, firstArchived + i, listId, number++));
      }
      int firstTrashed = 8053 + list * 6;
      for (int i = 0; i < 6; i++) {
        trashed
            .append(trashed.isEmpty() ? "" : ",")
            .append(
                ("(%d, 'Carte %d', -1, 0, 'none', '2026-11-20 12:00:00', %d, %d, 2101,"
                        + " NULL, '2026-11-24 09:00:00', 1)")
                    .formatted(firstTrashed + i, firstTrashed + i, listId, number++));
      }
    }
    sql.add(
        "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
            + " number, board_id) VALUES "
            + open);
    String columns =
        "INSERT INTO taskora.card (id, title, position, completed, priority, created_at, list_id,"
            + " number, board_id, archived_at, deleted_at, deleted_by_id) VALUES ";
    sql.add(columns + archived);
    sql.add(columns + trashed);
    sql.add("UPDATE taskora.board SET card_seq = 1000 WHERE id = 2101");
    BoardDatabase.rootExecute(sql);
  }

  /** Ids des cartes ouvertes semées : 8001 à 8040. */
  public static List<Integer> seededOpenCards() {
    return range(8001, 8040);
  }

  /** Ids des cartes archivées semées : 8041 à 8052. */
  public static List<Integer> seededArchivedCards() {
    return range(8041, 8052);
  }

  /** Ids des cartes semées dans la corbeille : 8053 à 8064. */
  public static List<Integer> seededTrashedCards() {
    return range(8053, 8064);
  }

  private static List<Integer> range(int from, int toInclusive) {
    List<Integer> out = new ArrayList<>();
    for (int i = from; i <= toInclusive; i++) {
      out.add(i);
    }
    return List.copyOf(out);
  }
}
