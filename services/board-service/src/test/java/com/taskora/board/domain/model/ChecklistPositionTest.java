package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.domain.model.ChildPositions.Positioned;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-CARD-046 — positions de checklist et de champs (E25 corrigé, B-ADR-15) : nouvel élément en
 * {@code max + 1} (0 si aucun), jamais en « nombre d'éléments » ; lecture par {@code (position,
 * id)}, ordre stable malgré les doublons hérités.
 */
class ChecklistPositionTest {

  @Test
  @DisplayName("SC-CARD-046 — aucun élément : position 0")
  void firstIsZero() {
    assertThat(ChildPositions.next(OptionalInt.empty())).isZero();
  }

  @Test
  @DisplayName(
      "SC-CARD-046 — 3 éléments (0, 1, 2), suppression du deuxième, ajout : position 3 (et non 2,"
          + " le nombre d'éléments)")
  void afterDeletionIsMaxPlusOne() {
    List<Integer> positions = new ArrayList<>(List.of(0, 1, 2));
    positions.remove(Integer.valueOf(1));
    int max = positions.stream().mapToInt(Integer::intValue).max().orElseThrow();
    assertThat(ChildPositions.next(OptionalInt.of(max)))
        .isEqualTo(3)
        .isNotEqualTo(positions.size());
  }

  @Test
  @DisplayName("SC-CARD-046 — doublons hérités (E25) : prochain = plus grande position + 1")
  void legacyDuplicates() {
    assertThat(ChildPositions.next(OptionalInt.of(1))).isEqualTo(2);
    assertThat(ChildPositions.next(OptionalInt.of(0))).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "SC-CARD-046 — lecture par (position, id) : doublons départagés par id, ordre identique"
          + " quel que soit l'ordre d'arrivée")
  void stableOrder() {
    List<Positioned> expected =
        List.of(
            new Positioned(41705, 0),
            new Positioned(41704, 1),
            new Positioned(41706, 1),
            new Positioned(41707, 2),
            new Positioned(41708, 3));
    Random random = new Random(46);
    for (int i = 0; i < 20; i++) {
      List<Positioned> shuffled = new ArrayList<>(expected);
      Collections.shuffle(shuffled, random);
      shuffled.sort(ChildPositions.ORDER);
      assertThat(shuffled).containsExactlyElementsOf(expected);
    }
  }
}
