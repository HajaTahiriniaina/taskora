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
 * numéros distincts et consécutifs, y compris quand les deux écrivent ensemble ; un tableau importé
 * par Symfony (une carte sans {@code idShort}, E14) continue après son plus grand numéro.
 *
 * <p>Décision B-ADR-14 point 12 (revue T2 B4-3) : sous 50 créations parallèles, <b>Symfony seul</b>
 * produit des interblocages 1213 (donc des 500) et des positions en double, car il ne verrouille
 * rien : c'est préexistant et hors de T2. « Jamais de 500 » et V1 (positions) ne sont donc exigés
 * que des requêtes <b>de board-service</b>. Pour les requêtes envoyées à Symfony, le test exige des
 * numéros distincts parmi les créations réussies, sans trou autre que ceux que ses propres échecs
 * expliquent (aucun trou s'il n'y a eu aucun échec), {@code card_seq} égal au plus grand numéro
 * (exigé seulement après une création-sonde par board-service, B-ADR-14 points 12 et 13 : Symfony
 * seul ne le garantit pas) et V3 ; il <b>compte et journalise</b> (sortie standard) les 500 de
 * Symfony au lieu d'échouer.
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

  /** Résultat d'une création : amont interrogé, statut, numéro (−1 hors 201). */
  private record Outcome(String base, int status, int number) {}

  /**
   * Autant de créations simultanées que d'amonts dans {@code bases}, réparties sur les listes ; un
   * résultat par appel.
   */
  private static List<Outcome> createInParallel(List<Integer> lists, List<String> bases) {
    List<Callable<Outcome>> tasks = new ArrayList<>();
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
        return new Outcome(base, r.statusCode(), number);
      });
    }
    return T2Compat.parallel(tasks);
  }

  /** Les requêtes de board-service : toutes en 201 (jamais de 500, jamais d'erreur). */
  private static void assertBoardServiceNeverFails(List<Outcome> results) {
    assertThat(results.stream().filter(o -> BOARD.equals(o.base())).map(Outcome::status))
        .as("board-service : statuts (0 × 500, tous 201)")
        .isNotEmpty()
        .containsOnly(201);
  }

  /**
   * Compte et journalise les statuts de Symfony (sortie standard) sans échouer ; rend le nombre de
   * créations de Symfony qui n'ont pas abouti (500 : interblocage 1213 chez Symfony, R7).
   */
  private static int logSymfonyOutcomes(String scenario, List<Outcome> results) {
    List<Outcome> symfony = results.stream().filter(o -> SYMFONY.equals(o.base())).toList();
    long created = symfony.stream().filter(o -> o.status() == 201).count();
    long errors500 = symfony.stream().filter(o -> o.status() == 500).count();
    long others = symfony.size() - created - errors500;
    System.out.printf(
        "[%s] Symfony : %d requêtes, %d × 201, %d × 500 (interblocages 1213 attendus : il ne verrouille pas les listes, R7), %d autre(s) statut(s)%n",
        scenario, symfony.size(), created, errors500, others);
    return (int) (symfony.size() - created);
  }

  /**
   * Numéros des créations réussies (tous amonts) : distincts ; compris entre {@code first} et le
   * plus grand ; les trous ne dépassent pas le nombre d'échecs de Symfony ({@code
   * symfonyFailures}), donc aucun trou sans échec. Puis une création-sonde par board-service : elle
   * reçoit un numéro supérieur au plus grand (B-ADR-14 point 13 : board-service répare {@code
   * card_seq} = {@code GREATEST(card_seq, MAX(number)) + 1}), à {@code symfonyFailures} près de
   * numéros brûlés par des échecs, et strictement supérieur à tout numéro du tableau ; après la
   * sonde, {@code card_seq} est égal au plus grand numéro du tableau (la création suivante reçoit
   * {@code sonde + 1}), aucun numéro n'est en double et le retard de {@code card_seq} relevé par
   * {@code verify} (V3.card_seq_behind) est revenu à la ligne de base {@code baseline}. Rien n'est
   * exigé de {@code card_seq} avant la sonde, pas même par {@code verify} : Symfony seul peut le
   * laisser en retard (B-ADR-14 points 12, 13 et 15), donc V3.card_seq_behind peut monter avant
   * elle sans que ce soit une erreur.
   *
   * @param baseline compteurs de {@code verify} pris avant toute écriture du test
   */
  private static void assertNumbering(
      List<Outcome> results,
      int first,
      int symfonyFailures,
      int board,
      int list,
      java.util.Map<String, Long> baseline) {
    List<Integer> numbers =
        results.stream().filter(o -> o.status() == 201).map(Outcome::number).sorted().toList();
    assertThat(numbers).as("numéros des créations réussies : distincts").doesNotHaveDuplicates();
    assertThat(numbers.getFirst()).as("premier numéro").isGreaterThanOrEqualTo(first);
    int max = numbers.getLast();
    int gaps = (max - first + 1) - numbers.size();
    assertThat(gaps)
        .as(
            "trous dans %s (autorisés : au plus %d, les échecs de Symfony)",
            numbers, symfonyFailures)
        .isBetween(0, symfonyFailures);
    if (symfonyFailures == 0) {
      assertThat(numbers)
          .as("numéros consécutifs")
          .containsExactlyElementsOf(IntStream.rangeClosed(first, max).boxed().toList());
      assertThat(numbers.getFirst()).isEqualTo(first);
    }
    // Peut montrer V3.card_seq_behind en hausse (recul de card_seq par Symfony) : légitime ici.
    java.util.Map<String, Long> verifyBefore = T2Compat.verifyCounters();
    int probe =
        T2Compat.createCardOnBoardService(alice, board, list, "Sonde card_seq")
            .get("number")
            .asInt();
    assertThat(probe)
        .as("la sonde de board-service dépasse le plus grand numéro (%d)", max)
        .isBetween(max + 1, max + 1 + symfonyFailures);
    // card_seq est rattrapé par la sonde (= plus grand numéro) : la création suivante est exacte.
    int next =
        T2Compat.createCardOnBoardService(alice, board, list, "Sonde 2").get("number").asInt();
    assertThat(next)
        .as("après la sonde, card_seq = plus grand numéro (%d)", probe)
        .isEqualTo(probe + 1);
    // verify (s'il est fourni) : V3.duplicate_numbers et V4 à V8 sans hausse, et plus aucun retard
    // de card_seq au-dessus de la ligne de base : la sonde de board-service l'a rattrapé.
    java.util.Map<String, Long> verifyAfter = T2Compat.verifyCounters();
    T2Compat.assertNoNewViolationsExceptSymfonyWrites(verifyBefore, verifyAfter);
    T2Compat.assertCardSeqRepaired(baseline, verifyBefore, verifyAfter);
    T2Compat.assertInvariants(BOARD, alice, board, false); // V3 : numéros distincts
  }

  @Test
  @DisplayName(
      "SC-CARD-002 — 50 créations parallèles par board-service dans 4 listes : numéros 1 à 50 distincts et consécutifs, 0 × 500, V1 et V3, card_seq = 50")
  void fiftyParallelCreationsOnBoardService() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros board-service");
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    java.util.Map<String, Long> baseline = T2Compat.verifyCounters(); // tableau neuf, sans carte
    List<Outcome> results = createInParallel(lists, repeat(BOARD, CARDS));
    assertBoardServiceNeverFails(results);
    assertNumbering(results, 1, 0, board, lists.getFirst(), baseline);
    T2Compat.assertInvariants(
        BOARD, alice, board); // V1 : positions 0..n-1, seulement board-service
  }

  @Test
  @DisplayName(
      "SC-CARD-002 (B-ADR-14 point 12) — 50 créations parallèles par Symfony seul : numéros distincts et consécutifs parmi les créations réussies, puis après une création-sonde de board-service card_seq = plus grand numéro et V3 ; ses 500 (interblocages) sont comptés et journalisés, pas exigés à 0")
  void fiftyParallelCreationsOnSymfony() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros Symfony");
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    java.util.Map<String, Long> baseline = T2Compat.verifyCounters(); // tableau neuf, sans carte
    List<Outcome> results = createInParallel(lists, repeat(SYMFONY, CARDS));
    int failures = logSymfonyOutcomes("SC-CARD-002 Symfony seul", results);
    assertThat(results)
        .as("au moins une création de Symfony aboutit")
        .anyMatch(o -> o.status() == 201);
    assertNumbering(results, 1, failures, board, lists.getFirst(), baseline);
    // V1 (positions) n'est pas exigé : Symfony ne verrouille pas les listes (B-ADR-14 point 12).
    T2Compat.assertInvariants(SYMFONY, alice, board, false);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (B-ADR-14 point 12) — 50 créations parallèles, 25 par board-service et 25 par Symfony sur la même base : 0 × 500 pour board-service ; numéros distincts et consécutifs parmi les créations réussies, puis après une création-sonde de board-service card_seq = plus grand numéro et V3 ; les 500 de Symfony sont journalisés")
  void fiftyParallelCreationsOnBothBackends() {
    int board = T2Compat.createBoard(SYMFONY, alice, "Numéros mêlés");
    List<Integer> lists = T2Compat.listIds(T2Compat.getBoard(SYMFONY, alice, board));
    java.util.Map<String, Long> baseline = T2Compat.verifyCounters(); // tableau neuf, sans carte
    List<String> bases = new ArrayList<>();
    for (int i = 0; i < CARDS; i++) {
      bases.add(i % 2 == 0 ? BOARD : SYMFONY);
    }
    List<Outcome> results = createInParallel(lists, bases);
    assertBoardServiceNeverFails(results);
    int failures = logSymfonyOutcomes("SC-CARD-032 mêlé", results);
    assertNumbering(results, 1, failures, board, lists.getFirst(), baseline);
    // V1 (positions) n'est pas exigé : Symfony ne verrouille pas les listes (B-ADR-14 point 12).
    T2Compat.assertInvariants(BOARD, alice, board, false);
    T2Compat.assertInvariants(SYMFONY, alice, board, false);
    // Chaque backend voit les cartes de l'autre : même nombre (créations réussies + les deux
    // sondes).
    long created = results.stream().filter(o -> o.status() == 201).count() + 2;
    assertThat(T2Compat.getBoard(BOARD, alice, board).get("cardCount").asInt())
        .isBetween((int) created, (int) created + failures);
    assertThat(T2Compat.getBoard(SYMFONY, alice, board).get("cardCount").asInt())
        .isEqualTo(T2Compat.getBoard(BOARD, alice, board).get("cardCount").asInt());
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
