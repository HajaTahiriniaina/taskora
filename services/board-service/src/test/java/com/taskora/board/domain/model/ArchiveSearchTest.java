package com.taskora.board.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * SC-ARCHIVE-006, P-T3-1 — {@code q} de la recherche dans les archives : trim de PHP puis 100
 * premiers points de code, la règle du {@code q} de {@link CardFilter}.
 */
class ArchiveSearchTest {
  private static final String EMOJI = "\uD83D\uDE00";

  @Test
  @DisplayName("SC-ARCHIVE-006 (P-T3-1) — q de 100 points de code inchangé ; le 101e est coupé")
  void cutAt100() {
    String hundred = "a".repeat(100);
    assertThat(ArchiveSearch.of(hundred).text()).isEqualTo(hundred);
    assertThat(ArchiveSearch.of(hundred + "b").text()).isEqualTo(hundred);
    assertThat(ArchiveSearch.of("a".repeat(5000)).text()).isEqualTo(hundred);
    assertThat(ArchiveSearch.of("paiement").text()).isEqualTo("paiement");
  }

  @Test
  @DisplayName("SC-ARCHIVE-006 (P-T3-1) — la coupe compte les points de code : emoji jamais coupé")
  void codePointsNotCharacters() {
    String last = "a".repeat(99) + EMOJI;
    assertThat(ArchiveSearch.of(last).text()).isEqualTo(last);
    assertThat(ArchiveSearch.of(last + "b").text()).isEqualTo(last);
    assertThat(ArchiveSearch.of(EMOJI.repeat(101)).text()).isEqualTo(EMOJI.repeat(100));
    assertThat(ArchiveSearch.of("a".repeat(100) + EMOJI).text()).isEqualTo("a".repeat(100));
  }

  @Test
  @DisplayName(
      "SC-ARCHIVE-006 (P-T3-1) — trim de PHP d'abord, coupe ensuite, sans second trim ; espace"
          + " insécable gardée")
  void trimThenCut() {
    assertThat(ArchiveSearch.of(" \t\n\r\0\u000B " + "a".repeat(100) + "   ").text())
        .isEqualTo("a".repeat(100));
    assertThat(ArchiveSearch.of("a".repeat(99) + " b").text()).isEqualTo("a".repeat(99) + " ");
    assertThat(ArchiveSearch.of("\u00A0" + "a".repeat(100)).text())
        .isEqualTo("\u00A0" + "a".repeat(99));
  }

  @Test
  @DisplayName("SC-ARCHIVE-006 (P-T3-1) — le motif LIKE porte sur le texte coupé, puis est échappé")
  void likePatternOfCutText() {
    String hundred = "a".repeat(99) + "%";
    assertThat(ArchiveSearch.of(hundred + "zzz").likePattern())
        .isEqualTo(CardFilter.likePattern(hundred));
    assertThat(ArchiveSearch.of(" #12 ").number()).hasValue(12);
  }
}
