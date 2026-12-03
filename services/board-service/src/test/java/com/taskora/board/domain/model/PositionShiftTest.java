package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.domain.model.PositionShift.Move;
import com.taskora.board.domain.model.PositionShift.Shift;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-006, SC-CARD-007, SC-CARD-033 (algorithme de décalage, unitaire) : la preuve se fait sur
 * un modèle en mémoire qui applique les décalages produits ; elle ne dépend d'aucune implémentation
 * interne (seulement du contrat documenté de {@link PositionShift}).
 */
class PositionShiftTest {
  private static final int FIRST_ID = 100;

  /** Cartes d'une liste : id → position, ids dans l'ordre de position. */
  private static Map<Integer, Integer> list(int count) {
    Map<Integer, Integer> cards = new LinkedHashMap<>();
    for (int i = 0; i < count; i++) {
      cards.put(FIRST_ID + i, i);
    }
    return cards;
  }

  /** Applique un décalage aux cartes autres que la carte déplacée. */
  private static void apply(Map<Integer, Integer> cards, Optional<Shift> shift, int movedId) {
    shift.ifPresent(s ->
        cards.replaceAll((id, pos) ->
            id != movedId && pos >= s.from() && pos <= s.to() ? pos + s.delta() : pos));
  }

  /** Ids triés par position ; échoue si les positions ne sont pas exactement 0..n-1. */
  private static List<Integer> orderedContiguous(Map<Integer, Integer> cards, String what) {
    List<Integer> byPosition = new ArrayList<>(cards.keySet());
    byPosition.sort((a, b) -> Integer.compare(cards.get(a), cards.get(b)));
    for (int i = 0; i < byPosition.size(); i++) {
      assertThat(cards.get(byPosition.get(i)))
          .as("%s : positions 0..n-1 sans trou ni doublon, obtenu %s", what, cards)
          .isEqualTo(i);
    }
    return byPosition;
  }

  @Test
  @DisplayName(
      "SC-CARD-006 — A,B,C,D,E : déplacer B en position 3 donne A,C,D,B,E, positions contiguës")
  void documentedExample() {
    Map<Integer, Integer> cards = list(5);
    int b = FIRST_ID + 1;

    Move move = PositionShift.withinList(5, 1, 3);
    apply(cards, move.inSourceList(), b);
    cards.put(b, move.finalPosition());

    assertThat(move.finalPosition()).isEqualTo(3);
    assertThat(move.inTargetList()).as("même liste : un seul décalage").isEmpty();
    assertThat(orderedContiguous(cards, "A,C,D,B,E"))
        .containsExactly(FIRST_ID, FIRST_ID + 2, FIRST_ID + 3, b, FIRST_ID + 4);
  }

  @Test
  @DisplayName("SC-CARD-006 — même position finale : aucun décalage, position inchangée")
  void samePositionChangesNothing() {
    for (int n = 1; n <= 6; n++) {
      for (int current = 0; current < n; current++) {
        Move move = PositionShift.withinList(n, current, current);
        assertThat(move.finalPosition()).as("n=%d p=%d", n, current).isEqualTo(current);
        assertThat(move.inSourceList()).as("n=%d p=%d", n, current).isEmpty();
        assertThat(move.inTargetList()).isEmpty();
      }
    }
  }

  @Test
  @DisplayName("SC-CARD-006 — position > n-1 ramenée à n-1, position négative ramenée à 0")
  void withinListClamps() {
    assertThat(PositionShift.withinList(5, 1, 99).finalPosition()).isEqualTo(4);
    assertThat(PositionShift.withinList(5, 1, 5).finalPosition()).isEqualTo(4);
    assertThat(PositionShift.withinList(5, 3, -1).finalPosition()).isZero();
    assertThat(PositionShift.withinList(5, 3, Integer.MIN_VALUE).finalPosition()).isZero();
    assertThat(PositionShift.withinList(5, 3, Integer.MAX_VALUE).finalPosition()).isEqualTo(4);
    assertThat(PositionShift.withinList(1, 0, 7).finalPosition()).isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-006 / 033 — dans la même liste, toutes combinaisons n ≤ 8 : positions contiguës et ordre attendu")
  void withinListExhaustive() {
    for (int n = 1; n <= 8; n++) {
      for (int current = 0; current < n; current++) {
        for (int requested = -2; requested <= n + 2; requested++) {
          Map<Integer, Integer> cards = list(n);
          int movedId = FIRST_ID + current;
          Move move = PositionShift.withinList(n, current, requested);
          apply(cards, move.inSourceList(), movedId);
          cards.put(movedId, move.finalPosition());

          int expectedFinal = Math.max(0, Math.min(requested, n - 1));
          List<Integer> expected = new ArrayList<>(list(n).keySet());
          expected.remove(Integer.valueOf(movedId));
          expected.add(expectedFinal, movedId);

          String what = "n=%d courante=%d demandée=%d".formatted(n, current, requested);
          assertThat(move.finalPosition()).as(what).isEqualTo(expectedFinal);
          assertThat(orderedContiguous(cards, what)).as(what).isEqualTo(expected);
          assertThat(move.inTargetList()).as(what).isEmpty();
        }
      }
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — vers une autre liste, toutes combinaisons : source resserrée, cible ouverte, positions contiguës")
  void toOtherListExhaustive() {
    for (int sourceCount = 1; sourceCount <= 6; sourceCount++) {
      for (int current = 0; current < sourceCount; current++) {
        for (int targetCount = 0; targetCount <= 6; targetCount++) {
          for (int requested = -2; requested <= targetCount + 2; requested++) {
            Map<Integer, Integer> source = list(sourceCount);
            Map<Integer, Integer> target = new LinkedHashMap<>();
            for (int i = 0; i < targetCount; i++) {
              target.put(500 + i, i);
            }
            int movedId = FIRST_ID + current;

            Move move = PositionShift.toOtherList(current, targetCount, requested);
            apply(source, move.inSourceList(), movedId);
            source.remove(movedId);
            apply(target, move.inTargetList(), movedId);
            target.put(movedId, move.finalPosition());

            int expectedFinal = Math.max(0, Math.min(requested, targetCount));
            List<Integer> targetOrder = new ArrayList<>();
            for (int i = 0; i < targetCount; i++) {
              targetOrder.add(500 + i);
            }
            targetOrder.add(expectedFinal, movedId);

            String what =
                "source=%d courante=%d cible=%d demandée=%d"
                    .formatted(sourceCount, current, targetCount, requested);
            assertThat(move.finalPosition()).as(what).isEqualTo(expectedFinal);
            assertThat(orderedContiguous(target, "cible, " + what)).as(what).isEqualTo(targetOrder);
            List<Integer> expectedSource = new ArrayList<>(list(sourceCount).keySet());
            expectedSource.remove(Integer.valueOf(movedId));
            assertThat(orderedContiguous(source, "source, " + what))
                .as(what)
                .isEqualTo(expectedSource);
          }
        }
      }
    }
  }

  @Test
  @DisplayName(
      "SC-CARD-007 — carte en position 1 de 3 vers une liste de 2 en position 0 : cible décalée, source resserrée")
  void documentedCrossListExample() {
    Move move = PositionShift.toOtherList(1, 2, 0);

    assertThat(move.finalPosition()).isZero();
    assertThat(move.inSourceList()).as("la carte 2 de la source remonte").isPresent();
    assertThat(move.inTargetList()).as("les 2 cartes de la cible descendent").isPresent();
  }

  @Test
  @DisplayName("SC-CARD-007 — position > n : fin de liste, rien à décaler dans la cible")
  void bottomOfTargetShiftsNothing() {
    assertThat(PositionShift.toOtherList(0, 2, 99).finalPosition()).isEqualTo(2);
    assertThat(PositionShift.toOtherList(0, 2, 99).inTargetList()).isEmpty();
    assertThat(PositionShift.toOtherList(0, 2, 2).inTargetList()).isEmpty();
    assertThat(PositionShift.toOtherList(0, 0, 5).finalPosition()).isZero();
    assertThat(PositionShift.toOtherList(0, 2, -4).finalPosition()).isZero();
    assertThat(PositionShift.toOtherList(0, 2, -4).inTargetList()).isPresent();
  }

  @Test
  @DisplayName(
      "SC-CARD-033 — resserrement après archivage ou corbeille : les suivantes remontent d'un cran")
  void closeGapShiftsFollowersUp() {
    assertThat(PositionShift.closeGap(1)).isEqualTo(new Shift(2, PositionShift.OPEN_ENDED, -1));
    assertThat(PositionShift.closeGap(0)).isEqualTo(new Shift(1, PositionShift.OPEN_ENDED, -1));
  }

  @Test
  @DisplayName(
      "SC-CARD-033 — création et restauration en bas de liste : position = nombre de cartes ouvertes")
  void appendIsOpenCount() {
    assertThat(PositionShift.appendPosition(0)).isZero();
    assertThat(PositionShift.appendPosition(4)).isEqualTo(4);
    assertThat(PositionShift.appendPosition(75)).isEqualTo(75);
  }
}
