package com.taskora.board.concurrency;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.support.BoardDatabase;
import com.taskora.board.support.LotAPositions;
import com.taskora.board.support.LotATestBase;
import com.taskora.board.support.T2Fixture;
import com.taskora.board.support.T2Requests;
import com.taskora.board.support.T2Requests.Paths;
import com.taskora.board.support.T2Sql;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * SC-CARD-002, SC-CARD-032 et SC-CARD-033 (revue T2 boucle 3, B8 ; B-ADR-14 points 13 et 16) —
 * créations de cartes dans une liste <b>pendant</b> des écritures qui ne prennent pas le verrou de
 * la ligne {@code board} : renommages de la liste, archivages et restaurations de la liste,
 * déplacements, archivages et restaurations de cartes. Board-service seul, sans Symfony.
 *
 * <p>Mécanisme reproduit : {@code card_seq} est d'abord mis en retard sur le plus grand numéro
 * (état que Symfony laisse), ce qui oblige la création à lire {@code MAX(number)} ; cette lecture
 * cohérente ouvre un instantané de lecture ; si une écriture validée entre-temps touche la liste ou
 * ses cartes, les lectures verrouillantes suivantes ({@code board_list … FOR UPDATE}, décompte
 * {@code LOCK IN SHARE MODE}) échouent en erreur 1020 (MariaDB 11.8, {@code
 * innodb_snapshot_isolation}), rejouée trois fois puis abandonnée en 500. Le test enchaîne {@value
 * #REPETITIONS} répétitions ; chacune lance en parallèle {@value #CREATORS} fils de création et
 * {@value #MUTATORS} fils d'écriture qui tournent tant que les créations ne sont pas toutes
 * terminées.
 *
 * <p>Exigences après chaque répétition : aucune 5xx, toutes les créations en 201, la métrique
 * {@code board.tx.retry.exhausted} inchangée, numéros distincts et supérieurs au plus grand numéro
 * de départ, {@code card_seq} = plus grand numéro du tableau, V1 (hors grande liste héritée) et V3
 * à zéro (et V2 à V8).
 */
@Tag("concurrency")
// Contexte Spring propre (clé de cache distincte) : la métrique board.tx.retry.exhausted de ce test
// ne doit pas fausser les ITs voisins qui l'exigent à zéro en valeur absolue (ListConcurrencyIT,
// CardNumberingConcurrencyIT) quand ce test est rouge.
@TestPropertySource(properties = "board.test.isolated-context=card-creation-under-writes")
class CardCreationUnderWritesIT extends LotATestBase {
  private static final int REPETITIONS = 20;
  private static final int CREATORS = 8;
  private static final int CREATIONS_PER_CREATOR = 6;
  private static final int MUTATORS = 8;
  private static final int BOARD = T2Fixture.BOARD;
  private static final int LIST_A = LotAPositions.LIST_A;
  private static final int LIST_B = LotAPositions.LIST_B;
  private static final int HIGHEST_SEEDED = 564;
  private static final int CARDS_PER_MUTATOR = 4;

  private record Call(String kind, int status, String body) {}

  private Call call(String kind, String method, String token, String path, String body) {
    RawResponse r = raw(method, token, path, body);
    return new Call(kind, r.status(), r.body());
  }

  /** Un fil de création : {@value #CREATIONS_PER_CREATOR} cartes, listes A et B alternées. */
  private Callable<List<Call>> creator(int index, List<String> tokens, Random random) {
    return () -> {
      List<Call> out = new ArrayList<>();
      for (int i = 0; i < CREATIONS_PER_CREATOR; i++) {
        int list = random.nextInt(4) == 0 ? LIST_B : LIST_A;
        out.add(
            call(
                "create",
                "POST",
                tokens.get((index + i) % tokens.size()),
                Paths.listCards(list),
                T2Requests.body("title", "Créée " + index + "-" + i)));
      }
      return out;
    };
  }

  /**
   * Un fil d'écriture : tourne jusqu'à {@code done}. Les fils {@code 0} à {@code 2} renomment la
   * liste A, le fil {@code 3} archive puis restaure la liste A, le fil {@code 4} renomme la liste B
   * ; les autres déplacent (dans la liste, vers l'autre liste), archivent et restaurent leurs
   * propres cartes (jamais deux fils sur la même carte : statuts déterministes).
   */
  private Callable<List<Call>> mutator(
      int index, List<String> tokens, AtomicBoolean done, Random random) {
    return () -> {
      List<Call> out = new ArrayList<>();
      String token = tokens.get(index % tokens.size());
      int round = 0;
      while (!done.get() && round < 400) {
        round++;
        if (index <= 2) {
          out.add(
              call(
                  "renameA",
                  "PATCH",
                  token,
                  Paths.list(LIST_A),
                  T2Requests.body("title", "Liste A " + index + "-" + round)));
        } else if (index == 3) {
          out.add(call("archiveListA", "POST", token, Paths.archiveList(LIST_A), null));
          out.add(call("restoreListA", "POST", token, Paths.restoreArchivedList(LIST_A), null));
        } else if (index == 4) {
          out.add(
              call(
                  "renameB",
                  "PATCH",
                  token,
                  Paths.list(LIST_B),
                  T2Requests.body("title", "Liste B " + round)));
        } else {
          int first = 8001 + (index - 5) * CARDS_PER_MUTATOR;
          int card = first + random.nextInt(CARDS_PER_MUTATOR);
          switch (round % 4) {
            case 0 ->
                out.add(
                    call(
                        "moveSame",
                        "POST",
                        token,
                        Paths.moveCard(card),
                        T2Requests.body("listId", LIST_A, "position", random.nextInt(8))));
            case 1 ->
                out.add(
                    call(
                        "moveCross",
                        "POST",
                        token,
                        Paths.moveCard(card),
                        T2Requests.body("listId", LIST_B, "position", random.nextInt(8))));
            case 2 -> out.add(call("archiveCard", "POST", token, Paths.archiveCard(card), null));
            default ->
                out.add(call("restoreCard", "POST", token, Paths.restoreArchivedCard(card), null));
          }
        }
      }
      return out;
    };
  }

  /** Résultat d'une répétition : écritures lancées et échecs constatés (vide si verte). */
  private record Outcome(int mutations, List<String> failures) {}

  private Outcome repetition(int rep, List<String> tokens, double exhaustedBefore)
      throws Exception {
    BoardDatabase.loadReference();
    BoardDatabase.loadT2();
    LotAPositions.seedTwoLists();
    // Symfony a laissé card_seq en retard : chaque création doit lire MAX(number).
    BoardDatabase.rootExecute("UPDATE taskora.board SET card_seq = 500 WHERE id = ?", BOARD);
    assertThat(T2Sql.cardSeq(BOARD)).as("état de départ posé en SQL").isLessThan(HIGHEST_SEEDED);
    List<Integer> numbersBefore = T2Sql.cardNumbers(BOARD);
    assertThat(Collections.max(numbersBefore)).isEqualTo(HIGHEST_SEEDED);

    AtomicBoolean done = new AtomicBoolean();
    AtomicInteger finished = new AtomicInteger();
    Random random = new Random(7000L + rep);
    List<Callable<List<Call>>> tasks = new ArrayList<>();
    for (int i = 0; i < CREATORS; i++) {
      Callable<List<Call>> creator = creator(i, tokens, new Random(random.nextLong()));
      tasks.add(() -> {
        try {
          return creator.call();
        } finally {
          if (finished.incrementAndGet() == CREATORS) {
            done.set(true);
          }
        }
      });
    }
    for (int i = 0; i < MUTATORS; i++) {
      tasks.add(mutator(i, tokens, done, new Random(random.nextLong())));
    }
    List<List<Call>> results = ConcurrentRequests.together(tasks);

    List<Call> creations = new ArrayList<>();
    List<Call> mutations = new ArrayList<>();
    for (int i = 0; i < results.size(); i++) {
      (i < CREATORS ? creations : mutations).addAll(results.get(i));
    }
    List<String> failures = new ArrayList<>();
    check(
        failures,
        "créations : toutes ont répondu",
        () -> assertThat(creations).hasSize(CREATORS * CREATIONS_PER_CREATOR));
    check(
        failures,
        "créations : 0 × 5xx, toutes en 201",
        () -> assertThat(creations.stream().map(Call::status).toList()).containsOnly(201));
    check(
        failures,
        "écritures concurrentes : 0 × 5xx",
        () -> assertThat(mutations.stream().filter(c -> c.status() >= 500).toList()).isEmpty());
    check(
        failures,
        "board.tx.retry.exhausted inchangée",
        () -> assertThat(LotAPositions.retryExhausted(context)).isEqualTo(exhaustedBefore));
    check(
        failures,
        "les écritures ont tourné pendant les créations",
        () -> assertThat(mutations).isNotEmpty());

    List<Integer> numbers = new ArrayList<>();
    for (Call c : creations) {
      if (c.status() == 201) {
        numbers.add(JSON.readTree(c.body()).get("number").asInt());
      }
    }
    check(
        failures, "numéros attribués distincts", () -> assertThat(numbers).doesNotHaveDuplicates());
    check(
        failures,
        "numéros attribués > plus grand numéro de départ",
        () -> assertThat(numbers).allMatch(n -> n > HIGHEST_SEEDED));
    List<Integer> after = T2Sql.cardNumbers(BOARD);
    check(
        failures, "numéros du tableau distincts", () -> assertThat(after).doesNotHaveDuplicates());
    check(
        failures,
        "card_seq = plus grand numéro du tableau",
        () -> assertThat(T2Sql.cardSeq(BOARD)).isEqualTo(Collections.max(after)));
    check(
        failures,
        "aucune carte perdue ni numéro brûlé",
        () -> assertThat(after).hasSize(numbersBefore.size() + numbers.size()));
    check(
        failures,
        "V1 (hors grande liste héritée) et V2 à V8 à zéro",
        this::assertInvariantsExceptBigList);
    check(
        failures,
        "V3.card_seq_behind et V3.duplicate_numbers à zéro",
        () ->
            assertThat(verifyReport().counters())
                .containsEntry("V3.card_seq_behind", 0L)
                .containsEntry("V3.duplicate_numbers", 0L));
    long serverErrors =
        creations.stream().filter(c -> c.status() >= 500).count()
            + mutations.stream().filter(c -> c.status() >= 500).count();
    if (!failures.isEmpty()) {
      failures.addFirst(
          "répétition %d : %d réponse(s) 5xx sur %d créations et %d écritures"
              .formatted(rep, serverErrors, creations.size(), mutations.size()));
    }
    return new Outcome(mutations.size(), failures);
  }

  private static void check(List<String> failures, String what, Runnable assertion) {
    try {
      assertion.run();
    } catch (AssertionError e) {
      String message = String.valueOf(e.getMessage()).strip().replaceAll("\\s+", " ");
      failures.add(
          what + " : " + (message.length() > 220 ? message.substring(0, 220) + "…" : message));
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-002 / SC-CARD-032 / SC-CARD-033 (B8) — créations dans une liste pendant des déplacements, archivages, restaurations et renommages de cartes et de la même liste, card_seq en retard, 20 répétitions : 0 × 5xx, aucune reprise épuisée, numéros distincts, card_seq = plus grand numéro, V1 et V3 à 0")
  void creationsAmidWritesOnTheSameList() throws Exception {
    double exhaustedAtStart = LotAPositions.retryExhausted(context);
    List<String> tokens = List.of(owner(), admin(), member(), member2());
    List<String> red = new ArrayList<>();
    int totalMutations = 0;
    for (int rep = 0; rep < REPETITIONS; rep++) {
      // Chaque répétition est jugée seule : la métrique est comparée à sa valeur avant elle.
      Outcome outcome = repetition(rep, tokens, LotAPositions.retryExhausted(context));
      totalMutations += outcome.mutations();
      if (!outcome.failures().isEmpty()) {
        red.add(String.join(" ; ", outcome.failures()));
      }
    }
    assertThat(red)
        .as(
            "%d répétition(s) rouge(s) sur %d (écritures concurrentes lancées : %d ; reprises"
                + " épuisées : %.0f)",
            red.size(),
            REPETITIONS,
            totalMutations,
            LotAPositions.retryExhausted(context) - exhaustedAtStart)
        .isEmpty();
    assertThat(LotAPositions.retryExhausted(context))
        .as("board.tx.retry.exhausted (board_tx_retry_exhausted_total)")
        .isEqualTo(exhaustedAtStart);
  }
}
