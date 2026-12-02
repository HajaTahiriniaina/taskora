package com.taskora.board.compat;

import static com.taskora.board.compat.CompatStack.BOARD;
import static com.taskora.board.compat.CompatStack.SYMFONY;
import static com.taskora.board.compat.CompatStack.json;
import static com.taskora.board.compat.CompatStack.send;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.compat.CompatStack.Account;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * SC-CARD-002, SC-CARD-032 — numérotation partagée par les deux backends sur la MÊME base : la
 * requête {@code LAST_INSERT_ID(card_seq + 1)} de Symfony et de board-service (R6, FA7) donne des
 * numéros distincts et consécutifs, jamais de 500, y compris quand les deux écrivent ensemble ; un
 * tableau importé par Symfony (une carte sans {@code idShort}, E14) continue après son plus grand
 * numéro ; les invariants V1 et V3 restent vrais.
 *
 * <p>Joué seulement avec {@code -Dcompat.t2.enabled=true} (demande CI B8, passes 1 à 3).
 */
@Tag("compat")
@EnabledIfSystemProperty(named = "compat.t2.enabled", matches = "true")
class CardNumberingCompatTest {
  private static final int CARDS = 50;

  static Account alice;

  @BeforeAll
  static void account() {
    CompatStack.requireBothUp();
    alice = CompatStack.register("Alice Numéros");
  }

  /**
   * {@code count} créations simultanées réparties sur les listes ; une paire (statut, numéro) par
   * appel.
   */
  private static List<int[]> createInParallel(List<Integer> lists, List<String> bases) {
    List<Callable<int[]>> tasks = new ArrayList<>();
    for (int i = 0; i < bases.size(); i++) {
      String base = bases.get(i);
      int list = lists.get(i % lists.size());
      String title = "Parallèle " + i;
      tasks.add(() -> {
        Response r =
            send(
                base,
                alice,
                "POST",
                "/api/lists/" + list + "/cards",
                "{\"title\":\"" + title + "\"}");
        int number = r.statusCode() == 201 ? json(r).get("number").asInt() : -1;
        return new int[] {r.statusCode(), number};
      });
    }
    return T2Compat.parallel(tasks);
  }

  private static void assertConsecutive(List<int[]> results, int first) {
    assertThat(results).extracting(r -> r[0]).as("statuts : 0 × 500, tous 201").containsOnly(201);
    List<Integer> numbers = results.stream().map(r -> r[1]).sorted().toList();
    assertThat(numbers)
        .as("numéros distincts et consécutifs")
        .containsExactlyElementsOf(IntStream.range(first, first + results.size()).boxed().toList());
  }

  @Test
  @DisplayName(
      "SC-CARD-002 — 50 créations parallèles par board-service dans 4 listes : numéros 1 à 50 distincts et consécutifs, 0 × 500")
  void fiftyParallelCreationsOnBoardService() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros board-service");
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    assertConsecutive(createInParallel(lists, repeat(BOARD, CARDS)), 1);
    T2Compat.assertInvariants(BOARD, alice, board);
  }

  @Test
  @DisplayName(
      "SC-CARD-002 — 50 créations parallèles par Symfony dans 4 listes : numéros 1 à 50 distincts et consécutifs, 0 × 500")
  void fiftyParallelCreationsOnSymfony() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros Symfony");
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    assertConsecutive(createInParallel(lists, repeat(SYMFONY, CARDS)), 1);
    T2Compat.assertInvariants(SYMFONY, alice, board);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 — 50 créations parallèles, 25 par board-service et 25 par Symfony sur la même base : 50 numéros consécutifs, 0 × 500, V1 et V3")
  void fiftyParallelCreationsOnBothBackends() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros mêlés");
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    List<String> bases = new ArrayList<>();
    for (int i = 0; i < CARDS; i++) {
      bases.add(i % 2 == 0 ? BOARD : SYMFONY);
    }
    assertConsecutive(createInParallel(lists, bases), 1);
    T2Compat.assertInvariants(BOARD, alice, board);
    T2Compat.assertInvariants(SYMFONY, alice, board);
    // Chaque backend voit les cartes de l'autre : même nombre, mêmes numéros.
    assertThat(T2Compat.getBoard(BOARD, alice, board).get("cardCount").asInt()).isEqualTo(CARDS);
    assertThat(T2Compat.getBoard(SYMFONY, alice, board).get("cardCount").asInt()).isEqualTo(CARDS);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 — tableau importé par Symfony (plus grand idShort 248, une carte sans idShort numérotée 249) : la prochaine carte reçoit 250, par board-service comme par Symfony")
  void importedBoardContinuesAfterHighestNumber() {
    for (String base : new String[] {BOARD, SYMFONY}) {
      int board =
          T2Compat.importTrello(
              alice, T2Compat.trelloExport("Import numéros " + base.hashCode(), 248, null));
      int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
      Response first =
          send(
              base,
              alice,
              "POST",
              "/api/lists/" + list + "/cards",
              "{\"title\":\"Après l'import\"}");
      assertThat(first.statusCode()).as(first.asString()).isEqualTo(201);
      assertThat(json(first).get("number").asInt())
          .as("numéro de la première carte créée par %s après l'import", base)
          .isEqualTo(250);
      // La suivante vient de l'autre backend : 251 (numéros partagés, jamais réutilisés).
      String other = BOARD.equals(base) ? SYMFONY : BOARD;
      Response second =
          send(
              other, alice, "POST", "/api/lists/" + list + "/cards", "{\"title\":\"Autre amont\"}");
      assertThat(second.statusCode()).as(second.asString()).isEqualTo(201);
      assertThat(json(second).get("number").asInt()).isEqualTo(251);
      T2Compat.assertInvariants(BOARD, alice, board);
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-032 / SC-CARD-003 — un numéro n'est jamais réutilisé : carte n° N mise à la corbeille puis restaurée, la création suivante reçoit N+1 sur les deux amonts")
  void numbersAreNeverReused() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros jamais réutilisés");
    int list = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board)).getFirst();
    int last = 0;
    for (String base : new String[] {BOARD, SYMFONY, BOARD, SYMFONY}) {
      var card = T2Compat.createCard(base, alice, list, "Numérotée " + (last + 1));
      assertThat(card.get("number").asInt()).isEqualTo(last + 1);
      last = card.get("number").asInt();
      int id = card.get("id").asInt();
      assertThat(send(base, alice, "DELETE", "/api/cards/" + id, null).statusCode()).isEqualTo(204);
      // Purge (T5 reste sur Symfony) : la carte la plus récente disparaît, son numéro ne revient
      // pas.
      assertThat(send(SYMFONY, alice, "DELETE", "/api/trash/cards/" + id, null).statusCode())
          .isEqualTo(204);
    }
    assertThat(last).isEqualTo(4);
  }

  private static List<String> repeat(String base, int count) {
    return IntStream.range(0, count).mapToObj(i -> base).toList();
  }
}
