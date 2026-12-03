package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.board.domain.model.ListReorder.Change;
import com.taskora.board.domain.model.ListReorder.OpenList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** SC-LIST-003, SC-LIST-011 (E29) : réordonnancement des listes, unitaire sur le domaine. */
class ListReorderTest {
  private static final int A = 11;
  private static final int B = 12;
  private static final int C = 13;
  private static final List<OpenList> OPEN =
      List.of(new OpenList(A, 0), new OpenList(B, 1), new OpenList(C, 2));

  @Test
  @DisplayName("SC-LIST-003 — A(0) B(1) C(2) et ids [C,A,B] : C=0, A=1, B=2")
  void documentedExample() {
    assertThat(ListReorder.compute(OPEN, List.of(C, A, B)))
        .containsExactly(new Change(A, 1), new Change(B, 2), new Change(C, 0));
  }

  @Test
  @DisplayName("SC-LIST-003 — même ordre : aucun changement à écrire")
  void sameOrderChangesNothing() {
    assertThat(ListReorder.compute(OPEN, List.of(A, B, C))).isEmpty();
  }

  @Test
  @DisplayName("SC-LIST-011 — E29 : [B,A,A] retient la première occurrence (B=0, A=1), C inchangée")
  void firstOccurrenceWins() {
    assertThat(ListReorder.compute(OPEN, List.of(B, A, A)))
        .containsExactly(new Change(A, 1), new Change(B, 0));
  }

  @Test
  @DisplayName("SC-LIST-011 — E29 : [A,A,C] laisse A=0 et C=2, B inchangée : aucun changement")
  void documentedDuplicateExample() {
    assertThat(ListReorder.compute(OPEN, List.of(A, A, C))).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-LIST-003 — ids inconnus ou d'un autre tableau ignorés mais ils occupent leur indice : C=2 inchangée, A=3")
  void unknownIdsConsumeIndexes() {
    List<Change> changes = ListReorder.compute(OPEN, List.of(999, 888, C, A));

    assertThat(changes).containsExactly(new Change(A, 3));
  }

  @Test
  @DisplayName(
      "SC-LIST-003 — liste absente de ids : position inchangée (doublon de position possible)")
  void listsMissingFromIdsKeepPosition() {
    // C est placée en 0 ; A garde 0, B garde 1 : C et A partagent la position 0.
    assertThat(ListReorder.compute(OPEN, List.of(C))).containsExactly(new Change(C, 0));
  }

  @Test
  @DisplayName("SC-LIST-003 — ids vide : rien à écrire")
  void emptyIdsChangesNothing() {
    assertThat(ListReorder.compute(OPEN, List.of())).isEmpty();
  }

  @Test
  @DisplayName("SC-LIST-003 — aucune liste ouverte : rien à écrire")
  void noOpenListsChangesNothing() {
    assertThat(ListReorder.compute(List.of(), List.of(A, B))).isEmpty();
  }

  @Test
  @DisplayName(
      "SC-LIST-011 — positions de départ non contiguës : la position devient l'indice, comparée à l'actuelle")
  void usesIndexNotRank() {
    List<OpenList> sparse = List.of(new OpenList(A, 5), new OpenList(B, 5), new OpenList(C, 9));

    assertThat(ListReorder.compute(sparse, List.of(A, B, C)))
        .containsExactly(new Change(A, 0), new Change(B, 1), new Change(C, 2));
  }
}
