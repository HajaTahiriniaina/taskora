package com.taskora.board.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * SC-CARD-032 (revue T2 boucle 3, B10 ; B-ADR-14 point 15 précisé) — comparateurs du contrôle
 * {@code verify} croisé de {@link T2Compat}, joués dans le build par défaut (sans pile) : ils
 * admettent seulement la hausse de V1, V2 et V3.card_seq_behind (écritures de Symfony sans verrou)
 * et restent capables de détecter une vraie régression de board-service.
 */
class T2CompatVerifyComparatorTest {
  private static final String SEQ_BEHIND = "V3.card_seq_behind";

  /** Tous les compteurs de {@code verify} à zéro, sauf ceux de {@code overrides}. */
  private static Map<String, Long> counters(Object... overrides) {
    Map<String, Long> m = new TreeMap<>();
    for (String name :
        List.of(
            "V1.open_card_positions",
            "V2.closed_card_positions",
            "V3.card_seq_behind",
            "V3.duplicate_numbers",
            "V4.owner",
            "V5.assignee_not_member",
            "V6.cover_other_board",
            "V6.field_value_other_board",
            "V6.label_other_board",
            "V7.card_list_board",
            "V8.outbox_failed",
            "V8.outbox_pending_stale")) {
      m.put(name, 0L);
    }
    for (int i = 0; i < overrides.length; i += 2) {
      m.put((String) overrides[i], ((Number) overrides[i + 1]).longValue());
    }
    return m;
  }

  // ------------------------------------------------------------------ code de sortie 2

  @ParameterizedTest(name = "[{index}] {0} en hausse")
  @ValueSource(strings = {"V1.open_card_positions", "V2.closed_card_positions", SEQ_BEHIND})
  @DisplayName(
      "SC-CARD-032 (B10) — code 2 de verify : la hausse de V1, V2 ou V3.card_seq_behind (écritures de Symfony sans verrou) est admise")
  void riseOfSymfonyDriftCountersIsAccepted(String counter) {
    assertThatCode(() ->
            T2Compat.assertNoRiseOutsideSymfonyWrites(
                counters(), counters(counter, 2), "verify.exit=2"))
        .doesNotThrowAnyException();
    assertThatCode(() ->
            T2Compat.assertNoNewViolationsExceptSymfonyWrites(counters(), counters(counter, 2)))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest(name = "[{index}] {0} en hausse")
  @ValueSource(
      strings = {
        "V3.duplicate_numbers",
        "V4.owner",
        "V5.assignee_not_member",
        "V6.cover_other_board",
        "V6.field_value_other_board",
        "V6.label_other_board",
        "V7.card_list_board",
        "V8.outbox_failed",
        "V8.outbox_pending_stale"
      })
  @DisplayName(
      "SC-CARD-032 (B10) — code 2 de verify : la hausse de V3.duplicate_numbers ou de V4 à V8 échoue")
  void riseOfAnyOtherCounterFails(String counter) {
    assertThatThrownBy(() ->
            T2Compat.assertNoRiseOutsideSymfonyWrites(
                counters(), counters(counter, 1), "verify.exit=2"))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(counter);
    assertThatThrownBy(() ->
            T2Compat.assertNoNewViolationsExceptSymfonyWrites(counters(), counters(counter, 1)))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(counter);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — une hausse admise ne masque pas une autre hausse dans la même exécution")
  void admittedRiseDoesNotHideAnotherRise() {
    Map<String, Long> after =
        counters("V1.open_card_positions", 3, SEQ_BEHIND, 1, "V3.duplicate_numbers", 1);

    assertThatThrownBy(
            () -> T2Compat.assertNoRiseOutsideSymfonyWrites(counters(), after, "verify.exit=2"))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("V3.duplicate_numbers");
  }

  // ------------------------------------------------------------------ après une création de
  // board-service

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — régression détectée : un card_seq_behind resté positif après la sonde de board-service (au-dessus de la ligne de base) fait échouer le contrôle")
  void seqBehindStillPositiveAfterBoardServiceProbeFails() {
    Map<String, Long> baseline = counters();
    Map<String, Long> beforeProbe = counters(SEQ_BEHIND, 1);
    Map<String, Long> afterProbe = counters(SEQ_BEHIND, 1);

    assertThatThrownBy(() -> T2Compat.assertCardSeqRepaired(baseline, beforeProbe, afterProbe))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("V3.card_seq_behind")
        .hasMessageContaining("régression");
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — régression détectée : la création de board-service fait elle-même monter card_seq_behind")
  void probeThatRaisesSeqBehindFails() {
    Map<String, Long> baseline = counters(SEQ_BEHIND, 2);
    Map<String, Long> beforeProbe = counters(SEQ_BEHIND, 1);
    Map<String, Long> afterProbe = counters(SEQ_BEHIND, 2);

    assertThatThrownBy(() -> T2Compat.assertCardSeqRepaired(baseline, beforeProbe, afterProbe))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("ne monte pas");
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — retard de Symfony avant la sonde (card_seq_behind 0 → 1) rattrapé par la sonde de board-service (1 → 0) : admis")
  void seqBehindRepairedByProbeIsAccepted() {
    Map<String, Long> baseline = counters();
    Map<String, Long> beforeProbe = counters(SEQ_BEHIND, 1);
    Map<String, Long> afterProbe = counters();

    assertThatCode(() -> T2Compat.assertNoRiseOutsideSymfonyWrites(baseline, beforeProbe, "x"))
        .doesNotThrowAnyException();
    assertThatCode(() -> T2Compat.assertCardSeqRepaired(baseline, beforeProbe, afterProbe))
        .doesNotThrowAnyException();
    assertThatCode(() -> T2Compat.assertNoNewViolationsExceptSymfonyWrites(beforeProbe, afterProbe))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — retard antérieur au test (ligne de base à 1) : la sonde ne doit pas l'aggraver, sans le reprocher au test")
  void preexistingLagIsNotBlamedOnTheTest() {
    Map<String, Long> baseline = counters(SEQ_BEHIND, 1);

    assertThatCode(() ->
            T2Compat.assertCardSeqRepaired(
                baseline, counters(SEQ_BEHIND, 2), counters(SEQ_BEHIND, 1)))
        .doesNotThrowAnyException();
    assertThatThrownBy(() ->
            T2Compat.assertCardSeqRepaired(
                baseline, counters(SEQ_BEHIND, 2), counters(SEQ_BEHIND, 2)))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — sans commande verify (aucun compteur) : sans objet, aucun échec")
  void withoutVerifyCommandNothingToCompare() {
    assertThatCode(() -> T2Compat.assertCardSeqRepaired(Map.of(), Map.of(), Map.of()))
        .doesNotThrowAnyException();
    assertThatCode(() -> T2Compat.assertNoNewViolationsExceptSymfonyWrites(Map.of(), Map.of()))
        .doesNotThrowAnyException();
  }

  // ------------------------------------------------------------------ numéro attribué

  @Test
  @DisplayName(
      "SC-CARD-032 (B10) — numéro attribué par board-service : strictement supérieur à tout numéro existant")
  void assignedNumberAboveExisting() {
    assertThatCode(() -> T2Compat.assertAssignedAboveExisting(List.of(1, 2, 7), 8))
        .doesNotThrowAnyException();
    assertThatCode(() -> T2Compat.assertAssignedAboveExisting(List.of(), 1))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> T2Compat.assertAssignedAboveExisting(List.of(1, 2, 7), 7))
        .isInstanceOf(AssertionError.class);
    assertThatThrownBy(() -> T2Compat.assertAssignedAboveExisting(List.of(1, 2, 7), 5))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("plus grand : 7");
  }

  @Test
  @DisplayName("SC-CARD-032 (B10) — un numéro en double parmi les cartes existantes fait échouer")
  void duplicateExistingNumberFails() {
    assertThatThrownBy(() -> T2Compat.assertAssignedAboveExisting(List.of(1, 2, 2), 3))
        .isInstanceOf(AssertionError.class);
    assertThat(T2Compat.mayRiseUnderSymfonyWrites("V3.duplicate_numbers")).isFalse();
    assertThat(T2Compat.mayRiseUnderSymfonyWrites(SEQ_BEHIND)).isTrue();
  }
}
