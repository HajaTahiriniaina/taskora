package com.taskora.notification.compat;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskora.notification.compat.T1MirrorSeed.Case;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * SC-NOTIF-021 — périmètre du miroir (sans pile : le corpus est symbolique) : échoue si un cas
 * n'est ni comparé ni rattaché à une divergence nommée (EN1, EN2, EN3, EN4, N-DV-8, N-DV-10), si
 * une divergence déclarée ne sert à aucun cas, si le corpus compte moins de 40 cas ou ne couvre pas
 * les 5 opérations, HEAD, OPTIONS, les 405 et les refus 401 et 404.
 */
@Tag("compat")
class MirrorScopeTest {
  private static final List<Case> CORPUS = T1MirrorSeed.corpus();

  @Test
  @DisplayName(
      "SC-NOTIF-021 la liste des divergences intentionnelles est exactement celle du contrat")
  void divergencesAreTheContractOnes() {
    assertThat(T1MirrorSeed.INTENTIONAL_DIVERGENCES)
        .containsExactlyInAnyOrder("EN1", "EN2", "EN3", "EN4", "N-DV-8", "N-DV-10");
  }

  @Test
  @DisplayName(
      "SC-NOTIF-021 au moins 40 cas ; chacun est comparé ou rattaché à une divergence nommée, avec ses attendus")
  void everyCaseIsComparedOrNamed() {
    assertThat(CORPUS).hasSizeGreaterThanOrEqualTo(40);
    for (Case c : CORPUS) {
      assertThat(c.compared() || T1MirrorSeed.INTENTIONAL_DIVERGENCES.contains(c.divergence()))
          .as("%s : divergence « %s » non nommée", c.label(), c.divergence())
          .isTrue();
      if (!c.compared() && !"N-DV-8".equals(c.divergence())) {
        assertThat(c.rule()).as("%s : attendus de la divergence", c.label()).isNotNull();
        assertThat(c.rule().reference()).as(c.label()).isEqualTo(c.divergence());
        assertThat(c.rule().symfony())
            .as("%s : réponses admises de Symfony", c.label())
            .isNotEmpty();
      }
    }
    assertThat(CORPUS.stream().map(Case::label).distinct().count()).isEqualTo(CORPUS.size());
  }

  @Test
  @DisplayName("SC-NOTIF-021 chaque divergence intentionnelle est exercée par au moins un cas")
  void everyDivergenceIsExercised() {
    Set<String> used = CORPUS.stream().map(Case::divergence).collect(Collectors.toSet());
    assertThat(used).containsAll(T1MirrorSeed.INTENTIONAL_DIVERGENCES);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-021 le corpus couvre les 5 opérations, HEAD, OPTIONS, les 405 (dont GET read-all et GET {id}) et les refus 401 et 404")
  void corpusCoversTheOperations() {
    Set<String> signatures =
        CORPUS.stream().map(c -> c.method() + " " + c.path()).collect(Collectors.toSet());
    assertThat(signatures)
        .contains(
            "GET /api/notifications",
            "GET /api/notifications/unread-count",
            "POST /api/notifications/read-all",
            "POST /api/notifications/{bobCard}/read",
            "DELETE /api/notifications/{bobCard}",
            "HEAD /api/notifications",
            "OPTIONS /api/notifications",
            "GET /api/notifications/read-all",
            "GET /api/notifications/{bobCard}");
    Set<String> labels = CORPUS.stream().map(Case::label).collect(Collectors.toSet());
    assertThat(labels)
        .anyMatch(l -> l.startsWith("401 "))
        .anyMatch(l -> l.startsWith("405 "))
        .anyMatch(l -> l.contains("inexistante"))
        .anyMatch(l -> l.contains("sans notification"));
    assertThat(CORPUS.stream().filter(Case::mutates).count()).isGreaterThanOrEqualTo(15);
  }

  @Test
  @DisplayName(
      "SC-NOTIF-021 les repères du corpus sont tous connus de la graine (aucun chemin orphelin)")
  void placeholdersAreKnown() {
    Set<String> known =
        Set.of(
            "bobCard",
            "bobCardPadded",
            "bobInvite",
            "bobJoined",
            "bobRemoved",
            "bobTrashedCard",
            "bobTrashedBoardCard",
            "carlaCard",
            "carlaNoCard",
            "missing");
    java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\{([A-Za-z]+)}");
    for (Case c : CORPUS) {
      var m = p.matcher(c.path());
      while (m.find()) {
        assertThat(known).as("%s : repère %s", c.label(), m.group(1)).contains(m.group(1));
      }
    }
  }
}
